package com.ft.sdk;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.RestrictTo;

import com.ft.sdk.garble.bean.ActionBean;
import com.ft.sdk.garble.bean.ActiveActionBean;
import com.ft.sdk.garble.bean.ActiveViewBean;
import com.ft.sdk.garble.bean.AppState;
import com.ft.sdk.garble.bean.CollectType;
import com.ft.sdk.garble.bean.ErrorSource;
import com.ft.sdk.garble.bean.ErrorType;
import com.ft.sdk.garble.bean.NetStatusBean;
import com.ft.sdk.garble.bean.NetworkStateBean;
import com.ft.sdk.garble.bean.ResourceBean;
import com.ft.sdk.garble.bean.ResourceParams;
import com.ft.sdk.garble.bean.ResourceType;
import com.ft.sdk.garble.bean.ViewBean;
import com.ft.sdk.garble.bean.ViewTrackingType;
import com.ft.sdk.garble.db.FTDataStoreManager;
import com.ft.sdk.garble.threadpool.EventConsumerThreadPool;
import com.ft.sdk.garble.threadpool.RunnerCompleteCallBack;
import com.ft.sdk.garble.utils.BatteryUtils;
import com.ft.sdk.garble.utils.Constants;
import com.ft.sdk.garble.utils.DeviceUtils;
import com.ft.sdk.garble.utils.HashMapUtils;
import com.ft.sdk.garble.utils.LogUtils;
import com.ft.sdk.garble.utils.Utils;
import com.ft.sdk.internal.anr.historical.FileHistoricalRumContextStore;
import com.ft.sdk.internal.anr.historical.ProcessRunIdentity;
import com.ft.sdk.internal.issue.FTIssueFieldEnricher;
import com.ft.sdk.internal.metrics.InteractionToNextViewMetric;
import com.ft.sdk.internal.RUMCustomKeys;

import org.json.JSONException;

import java.lang.ref.WeakReference;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.HttpsURLConnection;

/**
 * RUM data management, records Action, View, LongTask, Error, and statistics
 * {@link Constants#KEY_RUM_VIEW_ACTION_COUNT }
 * {@link Constants#KEY_RUM_ACTION_ERROR_COUNT}
 * , can be viewed through the <a href="https://docs.guance.com/real-user-monitoring/explorer/">Explorer</a>
 */
public class FTRUMInnerManager {
    private static final String TAG = Constants.LOG_TAG_PREFIX + "RUMGlobalManager";
    /**
     * Session reset event for intermittent operation (sleep in the middle) is 15 minutes
     */
    static final long MAX_RESTING_TIME = 900000000000L;
//    static final long MAX_RESTING_TIME = 1000000000L;//1 Second
    /**
     * Maximum reset event of continuous Session, 4 hours
     */
    static final long SESSION_EXPIRE_TIME = 14400000000000L;
//    static final long SESSION_EXPIRE_TIME = 5000000000L;//5 Seconds
    /**
     * Maximum storage value of Session
     */
    static final long SESSION_FILTER_CAPACITY = 5;
    private final ConcurrentHashMap<String, ResourceBean> resourceBeanMap = new ConcurrentHashMap<>();

    private final ArrayList<String> viewList = new ArrayList<>();

    private FTRUMInnerManager() {

    }

    private static class SingletonHolder {
        private static final FTRUMInnerManager INSTANCE = new FTRUMInnerManager();
    }

    public static FTRUMInnerManager get() {
        return FTRUMInnerManager.SingletonHolder.INSTANCE;
    }

    /**
     * {@link Constants#KEY_RUM_SESSION_ID}
     */
    private volatile String sessionId = Utils.getEmptyUUID();
    private volatile SessionSnapshot currentSession = new SessionSnapshot(sessionId, "unknown");
    private WeakReference<Object> automaticViewOwner;
    private boolean automaticView;
    private String rumAppId;
    private boolean persistHistoricalAnrContext;

    /**
     * Do not collect
     */
    private final LinkedList<String> notCollectArr = new LinkedList<>();


    /**
     * Do not collect Error Session id
     */
    private final LinkedList<String> notSessionErrorCollectArr = new LinkedList<>();

    /**
     * Current active View
     */
    private volatile ActiveViewBean activeView;
    private volatile FTInitialResourceIdentifier initialResourceIdentifier = new FTTimeBasedInitialResourceIdentifier();
    private volatile InteractionToNextViewMetric interactionToNextViewMetric = new InteractionToNextViewMetric();
    private final LinkedHashMap<String, ActiveViewBean> timingViews = new LinkedHashMap<>();
    private final LinkedHashMap<String, ViewBean> timingViewSummaries = new LinkedHashMap<>();
    private volatile boolean timingReleased;
    private volatile Object timingEpoch = new Object();

    private ActiveViewBean timingView(String id) {
        synchronized (timingViews) {
            return timingViews.get(id);
        }
    }

    private void attachViewTiming(ViewBean bean) {
        ActiveViewBean view = timingView(bean.getId());
        if (view == null) return; // Restored data keeps its persisted metrics, never recomputes monotonic time.
        bean.networkSettledTime = view.networkSettledMetric.resolve();
        bean.interactionToNextViewTime = interactionToNextViewMetric.resolve(bean.getId());
        view.networkSettledTime = bean.networkSettledTime;
        view.interactionToNextViewTime = bean.interactionToNextViewTime;
    }

    private void clearViewTiming() {
        synchronized (timingViews) {
            for (ActiveViewBean view : timingViews.values()) view.networkSettledMetric.stop();
            timingViews.clear();
            timingViewSummaries.clear();
        }
        interactionToNextViewMetric.clear();
    }

    /**
     * Synthetic View contexts used when RUM data is produced without a foreground View.
     */
    private final ConcurrentHashMap<String, ActiveViewBean> syntheticViewMap = new ConcurrentHashMap<>();

    /**
     * Current active Action
     */
    private ActiveActionBean activeAction;
    private final ConcurrentHashMap<String, ActiveActionBean> closingActions = new ConcurrentHashMap<>();


    /**
     * Record the time consumed when the activity is created
     */
    private final ConcurrentHashMap<String, ViewLoad> preActivityDuration = new ConcurrentHashMap<>();

    private static final class ViewLoad {
        final long duration;
        final long start;
        final long recordedAt = System.nanoTime();
        ViewLoad(long duration, long start) {
            this.duration = duration;
            this.start = start;
        }
    }

    private static final class SessionSnapshot {
        final String id;
        final String reason;
        SessionSnapshot(String id, String reason) {
            this.id = id;
            this.reason = reason;
        }
    }

    private SessionSnapshot sessionSnapshot() {
        return currentSession;
    }

    private ActiveViewBean newSessionView(String name, String referrer, long load) {
        SessionSnapshot session = sessionSnapshot();
        ActiveViewBean view = new ActiveViewBean(name, referrer, load, session.id, initialResourceIdentifier);
        view.setSessionStartReason(session.reason);
        return view;
    }

    private AppStateHistory appStateHistory() {
        return FTActivityManager.get().appStateHistory;
    }


    /**
     * Recent Session time, unit nanosecond
     */
    private long lastSessionTime = System.nanoTime();


    /**
     * Recent Action time
     * <p>
     * Note: AndroidTest will call this method {@link com.ft.test.base.FTBaseTest#setSessionExpire()}
     */
    private long lastUserActiveTime = lastSessionTime;

    /**
     * Sampling rate, {@link FTRUMConfig#samplingRate}
     */
    private float sampleRate = 1f;


    /**
     * Error session sampling rate
     */
    private float sessionErrorSampleError = 1f;

    private FTIssueFieldEnricher issueFieldEnricher = new FTIssueFieldEnricher(null);

    String getSessionId() {
        return currentSession.id;
    }

    private final Object sessionRefreshLock = new Object();

    /**
     * Check reset session_id
     *
     */
    private void checkSessionRefresh(boolean checkRefreshView) {
        checkSessionRefresh(checkRefreshView, null);
    }

    private void checkSessionRefresh(boolean checkRefreshView, String forcedReason) {
        synchronized (sessionRefreshLock) {
            long now = System.nanoTime();
            boolean longResting = now - lastUserActiveTime >= MAX_RESTING_TIME;
            boolean longTimeSession = now - lastSessionTime >= SESSION_EXPIRE_TIME;
            if (forcedReason != null || longTimeSession || longResting) {
                lastSessionTime = now;
                lastUserActiveTime = now;
                sessionId = Utils.randomUUID();
                currentSession = new SessionSnapshot(sessionId, forcedReason != null ? forcedReason
                        : longTimeSession ? "max_duration" : "inactivity_timeout");
                LogUtils.d(TAG, "Session Track -> New SessionId:" + sessionId + ",longTimeSessionReset:" + longTimeSession);
                checkSessionKeep(sessionId, sampleRate, sessionErrorSampleError);

                if (checkRefreshView) {
                    closeSyntheticViews();
                    ActiveViewBean viewBean = activeView;
                    if (viewBean != null && !viewBean.isClose()) {
                        viewBean.close();
                        closeView(viewBean);

                        String viewName = viewBean.getViewName();
                        String viewReferrer = viewBean.getViewReferrer();
                        HashMap<String, Object> property = RUMCustomKeys.copy(viewBean.getProperty());
                        long loadTime = -1;

                        viewBean = newSessionView(viewName, viewReferrer, loadTime);
                        activeView = viewBean;
                        createNewView(viewBean, property);
                        LogUtils.d(TAG, "Session Track -> checkRefreshView sessionId:" + viewBean.getSessionId() + ",viewId:" + viewBean.getId());
                    }
                }
            } else {
                lastUserActiveTime = now;
            }
        }
        updateSessionReplay(sessionId, false);
        //        boolean isAppForward = FTApplication.isAppForward;
//        if (isAppForward) {
        //As long as there is RUM data collection activity, the user time will be extended, including background
//        }
    }

    /**
     *
     */
    public void forceRefreshSessionReplay() {
        updateSessionReplay(sessionId, true);
    }


    /**
     * Hot update with sample rate and session error sample rate
     *
     * @param sampleRate              sample rate
     * @param sessionErrorSampleError session error sample rate
     * @return true if forceRefreshSessionId was executed, false otherwise
     */
    boolean hotUpdate(Float sampleRate, Float sessionErrorSampleError) {
        if (sampleRate == null && sessionErrorSampleError == null) return false;

        if (sampleRate != null) {
            this.sampleRate = sampleRate;
        }
        if (sessionErrorSampleError != null) {
            this.sessionErrorSampleError = sessionErrorSampleError;
        }

        boolean needRefresh = false;
        CollectType collectType = checkSessionWillCollect(sessionId);
        if (collectType.equals(CollectType.NOT_COLLECT)) {
            if (sampleRate != null) {
                if (sampleRate == 1f) {
                    needRefresh = true;
                }
            }
            if (sessionErrorSampleError != null) {
                if (sessionErrorSampleError == 1f) {
                    needRefresh = true;
                }
            }
        } else if (collectType.equals(CollectType.COLLECT_BY_SAMPLE)) {
            if (sampleRate != null) {
                if (sampleRate == 0f) {
                    needRefresh = true;
                }
            }
        } else if (collectType.equals(CollectType.COLLECT_BY_ERROR_SAMPLE)) {
            if (sampleRate != null) {
                if (sampleRate == 1f || sampleRate == 0f) {
                    needRefresh = true;
                }
            }
            if (sessionErrorSampleError != null) {
                if (sessionErrorSampleError == 0f) {
                    needRefresh = true;
                }
            }
        }

        if (needRefresh) {
            checkSessionRefresh(true, "sampling_changed");
            return true;
        }
        return false;
    }

    void forceRefreshSessionId() {
        checkSessionRefresh(true, "unknown");
    }

    /**
     * @param sessionId
     */
    private void updateSessionReplay(String sessionId, boolean forceFresh) {
        if (!FTSdk.isSessionReplaySupport()) return;
        CollectType collectType = checkSessionWillCollect(sessionId);
        SessionReplayBridge.sendSessionRenewed(sessionId, collectType, forceFresh);

    }

    /**
     * @return
     */
    Map<String, Object> getCurrentViewSession() {
        Map<String, Object> hashMap = new HashMap<>();
        hashMap.put(Constants.KEY_RUM_SESSION_ID, sessionId);
        ActiveViewBean currentView = activeView;
        String viewId = currentView == null ? null : currentView.getId();
        hashMap.put(Constants.KEY_RUM_VIEW_ID, viewId == null ? SessionReplayBridge.NULL_UUID : viewId);
        hashMap.put(Constants.KEY_RUM_VIEW_IS_ACTIVE,
                currentView != null && !currentView.isClose());
        hashMap.put("application_id", getApplicationID());
        Map<String, Object> map = SessionReplayBridge.getTagLinkMap();
        if (currentView != null) {
            Map<String, Object> viewMeta = new HashMap<>();
            viewMeta.put(SessionReplayBridge.VIEW_RECORDS_COUNT_KEY, currentView.getRecordsCount());
            hashMap.put(viewId, viewMeta);
            Map<String, Object> filedMap = SessionReplayBridge.getFieldLinkMap().get(currentView.getId());
            if (filedMap != null) {
                map.putAll(filedMap);
            }
        }
        if (!map.isEmpty()) {
            hashMap.put("globalContext", map);
        }
        return hashMap;
    }

    String getApplicationID() {
        return rumAppId == null ? SessionReplayBridge.NULL_UUID : rumAppId;
    }

    private RUMViewContext resolveRUMViewContext() {
        return resolveRUMViewContext(null);
    }

    private RUMViewContext resolveActionRUMViewContext(String actionType, long startTime, long duration) {
        if (isLaunchActionType(actionType)) {
            ActiveViewBean launchView = ensureSyntheticView(Constants.VIEW_NAME_APPLICATION_LAUNCH, startTime);
            return RUMViewContext.fromView(launchView);
        }
        return resolveRUMViewContext();
    }

    private RUMViewContext resolveRUMViewContext(AppState state) {
        return resolveRUMViewContext(state, false);
    }

    private RUMViewContext resolveRUMViewContext(AppState state, boolean preferActiveView) {
        AppState currentState = state == null ? FTActivityManager.get().getAppState() : state;
        ActiveViewBean viewBean = activeView;
        if ((preferActiveView || currentState != AppState.BACKGROUND)
                && viewBean != null && !viewBean.isClose()) {
            return RUMViewContext.fromView(viewBean);
        }

        String viewName = resolveFallbackViewName(currentState);
        return RUMViewContext.fromView(ensureSyntheticView(viewName, Utils.getCurrentNanoTime()));
    }

    private String resolveFallbackViewName(AppState state) {
        if (state == AppState.STARTUP) {
            return Constants.VIEW_NAME_APPLICATION_LAUNCH;
        } else if (state == AppState.BACKGROUND) {
            return Constants.VIEW_NAME_BACKGROUND;
        } else {
            return Constants.VIEW_NAME_ROOT_FALLBACK;
        }
    }

    private synchronized ActiveViewBean ensureSyntheticView(String viewName, long startTime) {
        ActiveViewBean viewBean = syntheticViewMap.get(viewName);
        if (viewBean == null || viewBean.isClose()) {
            viewBean = newSessionView(viewName, Constants.VIEW_NAME_ROOT, -1);
            viewBean.setStartTime(startTime);
            syntheticViewMap.put(viewName, viewBean);
            createNewView(viewBean, null, false);
        }
        return viewBean;
    }

    private synchronized ActiveViewBean restartSyntheticView(String viewName) {
        ActiveViewBean viewBean = syntheticViewMap.get(viewName);
        if (viewBean != null && !viewBean.isClose()) {
            viewBean.close();
            closeView(viewBean);
        }
        viewBean = newSessionView(viewName, Constants.VIEW_NAME_ROOT, -1);
        syntheticViewMap.put(viewName, viewBean);
        createNewView(viewBean, null, false);
        return viewBean;
    }

    private synchronized void closeSyntheticView(ActiveViewBean viewBean, long duration) {
        if (viewBean != null && !viewBean.isClose()) {
            viewBean.setClose(true);
            viewBean.setTimeSpent(Math.max(0, duration));
            closeView(viewBean);
        }
    }

    private synchronized void closeSyntheticViews() {
        for (ActiveViewBean viewBean : syntheticViewMap.values()) {
            if (viewBean != null && !viewBean.isClose()) {
                viewBean.close();
                closeView(viewBean);
            }
        }
    }

    private synchronized void closeSyntheticViewsExcept(String viewNameToKeep) {
        for (Map.Entry<String, ActiveViewBean> entry : syntheticViewMap.entrySet()) {
            ActiveViewBean viewBean = entry.getValue();
            if (!entry.getKey().equals(viewNameToKeep) && viewBean != null && !viewBean.isClose()) {
                viewBean.close();
                closeView(viewBean);
            }
        }
    }

    private boolean isLaunchActionType(String actionType) {
        return Constants.ACTION_TYPE_LAUNCH_COLD.equals(actionType)
                || Constants.ACTION_TYPE_LAUNCH_WARM.equals(actionType)
                || Constants.ACTION_TYPE_LAUNCH_HOT.equals(actionType);
    }

    private void closeLaunchViewIfForegroundViewIsActive(long duration) {
        ActiveViewBean currentView = activeView;
        if (currentView != null && !currentView.isClose()) {
            closeSyntheticView(syntheticViewMap.get(Constants.VIEW_NAME_APPLICATION_LAUNCH), duration);
        }
    }

    void onAppBackground() {
        onAppBackground(Utils.getCurrentNanoTime());
    }

    void onAppBackground(long boundary) {
        ActiveViewBean view = activeView;
        if (automaticView && view != null && !view.isClose()) {
            FTMonitorManager.get().attachMonitorData(view);
            view.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
            view.setClose(true);
            view.setTimeSpent(Math.max(0, boundary - view.getStartTime()));
            closeView(view);
        }
        preActivityDuration.clear();
        closeSyntheticViewsExcept(Constants.VIEW_NAME_BACKGROUND);
        restartSyntheticView(Constants.VIEW_NAME_BACKGROUND);
    }

    private static class RUMViewContext {
        final String viewId;
        final String viewName;
        final String viewReferrer;
        final boolean hasReplay;

        RUMViewContext(String viewId, String viewName, String viewReferrer, boolean hasReplay) {
            this.viewId = viewId;
            this.viewName = viewName;
            this.viewReferrer = viewReferrer;
            this.hasReplay = hasReplay;
        }

        static RUMViewContext fromView(ActiveViewBean viewBean) {
            return new RUMViewContext(
                    viewBean.getId(),
                    viewBean.getViewName(),
                    viewBean.getViewReferrer(),
                    viewBean.isHasReplay());
        }
    }

    private String getActionId() {
        ActiveActionBean actionBean = activeAction;
        return actionBean == null ? null : actionBean.getId();
    }

    void addDiscreteAction(String actionName, String actionType, long duration, HashMap<String, Object> property) {
        long eventTime = Utils.getCurrentNanoTime();
        recordCompletedAction(actionName, actionType, duration, eventTime, property, appStateHistory().at(eventTime));
    }

    void addAction(String actionName, String actionType, long duration, long startTime) {
        addAction(actionName, actionType, duration, startTime, null);
    }

    void addAction(String actionName, String actionType, long duration, long startTime, HashMap<String, Object> property) {
        recordCompletedAction(actionName, actionType, duration, startTime, property, appStateHistory().during(startTime, duration));
    }

    private void recordCompletedAction(String actionName, String actionType, long duration, long startTime,
                                       HashMap<String, Object> property, String appState) {
        long interactionTime = System.nanoTime();
        checkSessionRefresh(true);
        RUMViewContext viewContext = resolveActionRUMViewContext(actionType, startTime, duration);

        SessionSnapshot session = sessionSnapshot();
        ActiveActionBean activeAction = new ActiveActionBean(actionName, actionType,
                session.id, viewContext.viewId, viewContext.viewName, viewContext.viewReferrer, false);
        activeAction.setSessionStartReason(session.reason);
        activeAction.setClose(true);
        activeAction.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
        activeAction.setDuration(duration);
        activeAction.setStartTime(startTime);
        // Immediate Actions use the API event time, independent of wall-clock adjustments or duration.
        activeAction.setStartTimeNanoForDuration(interactionTime);
        activeAction.setHasReplay(viewContext.hasReplay);
        if (property != null) {
            RUMCustomKeys.putUserProperties(activeAction.getProperty(), property);
        }
        activeAction.setCollectType(checkSessionWillCollect(activeAction.getSessionId()));
        activeAction.frozenAppState = appState;
        initAction(activeAction, true);
        if (isLaunchActionType(actionType)) {
            closeLaunchViewIfForegroundViewIsActive(duration);
        }
//        this.lastUserActiveTime = activeAction.getStartTime();
    }

    /**
     * Add action
     *
     * @param actionName action name
     * @param actionType action type
     */
    void startAction(String actionName, String actionType) {
        startAction(actionName, actionType, false);
    }

    /**
     * Add action
     *
     * @param actionName action name
     * @param actionType action type
     * @param property   additional attribute parameters
     */
    void startAction(String actionName, String actionType, HashMap<String, Object> property) {
        startAction(actionName, actionType, false, property);
    }

    /**
     * Add action
     *
     * @param actionName action name
     * @param actionType action type
     * @param needWait   whether to wait
     */
    void startAction(String actionName, String actionType, boolean needWait) {
        startAction(actionName, actionType, needWait, null);
    }

    /**
     * Start action
     *
     * @param actionName action name
     * @param actionType action type
     * @param needWait   whether to wait
     * @param property   additional attribute parameters
     */
    void startAction(String actionName, String actionType, boolean needWait, HashMap<String, Object> property) {
        checkSessionRefresh(true);
        checkActionClose();
        ActiveActionBean actionBean = activeAction;
        if (actionBean == null || actionBean.isClose()) {
            RUMViewContext viewContext = resolveRUMViewContext();
            SessionSnapshot session = sessionSnapshot();
            actionBean = new ActiveActionBean(actionName, actionType, session.id,
                    viewContext.viewId, viewContext.viewName, viewContext.viewReferrer, needWait);
            actionBean.setSessionStartReason(session.reason);
            activeAction = actionBean;
            actionBean.setHasReplay(viewContext.hasReplay);
            if (property != null) {
                RUMCustomKeys.putUserProperties(actionBean.getProperty(), property);
            }
            actionBean.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
            actionBean.setCollectType(checkSessionWillCollect(actionBean.getSessionId()));
            initAction(actionBean, false);
//            this.lastUserActiveTime = activeAction.getStartTime();

            mHandler.removeCallbacks(mActionRecheckRunner);
            mHandler.postDelayed(mActionRecheckRunner, 5000);
        }
    }

    /**
     * Check if action needs to be closed
     */
    private void checkActionClose() {
        ActiveActionBean actionBean = activeAction;
        if (actionBean == null || actionBean.summaryGenerated) return;
        ActiveViewBean viewBean = activeView;
        long now = System.nanoTime();
        long lastActionTime = actionBean.getStartTimeNanoForDuration();
        boolean waiting = actionBean.isNeedWaitAction() && (viewBean != null && !viewBean.isClose());
        boolean timeOut = now - lastActionTime > ActiveActionBean.ACTION_NEED_WAIT_TIME_OUT;
        boolean needClose = !waiting
                && (now - lastActionTime > ActiveActionBean.ACTION_NORMAL_TIME_OUT)
                || timeOut || (viewBean != null && !viewBean.getId().equals(actionBean.getViewId()));
        if (needClose || actionBean.isClose()) {
            if (!actionBean.isClose()) actionBean.close();
            closeAction(actionBean, timeOut);
        }
    }

    /**
     * Stop action
     */
    void stopAction() {
        ActiveActionBean actionBean = activeAction;
        if (actionBean == null) return;
        if (actionBean.isNeedWaitAction() && !actionBean.isClose()) {
            actionBean.interactionStopTimeNano = System.nanoTime();
            actionBean.close();
            closeAction(actionBean, false);
        }
    }

    /**
     * create resource relative map
     *
     * @param resourceId resource unique id
     * @return
     */
    ResourceBean onCreateResource(String resourceId) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean == null) {
            bean = new ResourceBean();
            resourceBeanMap.put(resourceId, bean);
        }
        return bean;
    }

    /**
     * resource start
     *
     * @param resourceId resource Id
     */
    void startResource(String resourceId) {
        startResource(resourceId, null);
    }

    /**
     * resource start
     *
     * @param resourceId resource Id
     */
    void startResource(String resourceId, HashMap<String, Object> property) {
        startResource(resourceId, property, false);
    }

    void startURLConnectionResource(String resourceId, long startedAt, long wallTime) {
        ResourceBean bean = onCreateResource(resourceId);
        bean.id = resourceId;
        bean.startTimeNanoForDuration = startedAt;
        bean.startTime = wallTime;
        startResource(resourceId, null, true);
    }

    private void startResource(String resourceId, HashMap<String, Object> property, boolean urlConnection) {
        checkSessionRefresh(true);
        ResourceBean bean = onCreateResource(resourceId);
        LogUtils.d(TAG, "startResource:" + resourceId);
        if (property != null) {
            RUMCustomKeys.putUserProperties(bean.property, property);
        }
        NetworkStateBean networkState = FTNetworkListener.get().getNetworkStateBean();
        bean.networkAvailable = networkState.isNetworkAvailable();
        bean.networkValidated = networkState.getNetworkValidated();
        bean.networkDownlinkKbps = networkState.getNetworkDownlinkKbps();
        bean.networkUplinkKbps = networkState.getNetworkUplinkKbps();
        bean.networkSignalStrength = networkState.getNetworkSignalStrength();
        attachRUMRelativeForResource(bean);
        ActiveViewBean resourceView = timingView(bean.viewId);
        if (!timingReleased && resourceView != null && !resourceView.isClose()) {
            boolean register;
            synchronized (bean) {
                register = !bean.networkSettledRegistrationStarted;
                bean.networkSettledRegistrationStarted = true;
            }
            Object registrationEpoch = timingEpoch;
            if (register && resourceView.networkSettledMetric.resourceStarted(resourceId, bean.startTimeNanoForDuration)) {
                if (!timingReleased && timingEpoch == registrationEpoch && !resourceView.isClose()) {
                    bean.networkSettledMetric = resourceView.networkSettledMetric;
                } else {
                    resourceView.networkSettledMetric.resourceFinished(resourceId, null);
                }
            }
        }
        final String actionId = bean.actionId;
        final String viewId = bean.viewId;
        runResourcePending(urlConnection, bean, true, new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().increaseViewPendingResource(viewId);
                if (urlConnection) bean.urlConnectionViewPending = true;
                FTDataStoreManager.get().increaseActionPendingResource(actionId);
                if (urlConnection) bean.urlConnectionActionPending = true;
            }
        });
    }

    /**
     * resource end
     *
     * @param resourceId resource Id
     */
    void stopResource(String resourceId) {
        LogUtils.d(TAG, "stopResource:" + resourceId);
        stopResource(resourceId, null);
    }

    /**
     * @param resourceId resource unique uuid
     * @param property   additional attribute parameters
     */
    void stopResource(final String resourceId, HashMap<String, Object> property) {
        stopResource(resourceId, property, false);
    }

    void stopURLConnectionResource(String resourceId) {
        stopResource(resourceId, null, true);
    }

    private void stopResource(final String resourceId, HashMap<String, Object> property, boolean urlConnection) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean != null) {
            if (property != null) {
                RUMCustomKeys.putUserProperties(bean.property, property);
            }
            final String actionId = bean.actionId;
            final String viewId = bean.viewId;
            bean.endTimeNanoForDuration = System.nanoTime();
            if (urlConnection) {
                FTDataStoreManager.get().increaseViewResource(viewId);
                FTDataStoreManager.get().increaseActionResource(actionId);
            } else {
                increaseResourceCount(viewId, actionId);
            }
            runResourcePending(urlConnection, bean, false, new Runnable() {
                @Override
                public void run() {
                    FTDataStoreManager.get().reduceViewPendingResource(viewId);
                    if (urlConnection) bean.urlConnectionViewPending = false;
                    FTDataStoreManager.get().updateViewUpdateTime(viewId, System.currentTimeMillis());
                    FTDataStoreManager.get().reduceActionPendingResource(actionId);
                    ActiveActionBean closingAction = actionId == null ? null : closingActions.get(actionId);
                    if (closingAction != null) closeAction(closingAction, false);
                    if (urlConnection) bean.urlConnectionActionPending = false;
                    FTTraceManager.get().removeByStopResource(resourceId);
                }
            });
            if (urlConnection) checkActionClose();
            generateRumData();
        }
    }

    private void runResourcePending(boolean urlConnection, ResourceBean bean, boolean starting, Runnable task) {
        EventConsumerThreadPool.get().execute(() -> {
            if (urlConnection) {
                synchronized (FTURLConnectionResourceReporter.LOCK) {
                    try {
                        if (!bean.urlConnectionDiscarded) task.run();
                    } finally {
                        if (starting) FTURLConnectionResourceReporter.pendingStartProcessed(bean.id);
                    }
                }
            } else {
                task.run();
            }
        });
    }

    /** Balance a dispatched OkHttp request abandoned before its content could be recorded. */
    void discardOkHttpResource(String resourceId, boolean stopped) {
        ResourceBean bean = resourceBeanMap.remove(resourceId);
        if (bean == null) return;
        if (bean.networkSettledMetric != null) {
            bean.networkSettledMetric.resourceFinished(resourceId, null);
        }
        EventConsumerThreadPool.get().execute(() -> {
            // This runs after the queued start (and, if present, stop) bookkeeping.
            if (!stopped) {
                FTDataStoreManager.get().reduceViewPendingResource(bean.viewId);
                FTDataStoreManager.get().reduceActionPendingResource(bean.actionId);
                ActiveActionBean closingAction = bean.actionId == null ? null : closingActions.get(bean.actionId);
                if (closingAction != null) closeAction(closingAction, false);
            }
            FTTraceManager.get().removeByStopResource(resourceId);
            FTTraceManager.get().removeByAddResource(resourceId);
            generateRumData(true);
        });
    }

    /** URLConnection abandonment: balance pending without counting a completed Resource or error. */
    void discardResource(String resourceId) {
        ResourceBean bean = resourceBeanMap.remove(resourceId);
        if (bean != null) {
            bean.urlConnectionDiscarded = true;
            if (bean.networkSettledMetric != null
                    && bean.networkSettledMetric.resourceFinished(resourceId, null)) {
                generateRumData(true);
            }
            if (bean.urlConnectionViewPending) {
                FTDataStoreManager.get().reduceViewPendingResource(bean.viewId);
                bean.urlConnectionViewPending = false;
            }
            if (bean.urlConnectionActionPending) {
                FTDataStoreManager.get().reduceActionPendingResource(bean.actionId);
                ActiveActionBean closingAction = bean.actionId == null ? null : closingActions.get(bean.actionId);
                if (closingAction != null) closeAction(closingAction, false);
                bean.urlConnectionActionPending = false;
            }
        }
        FTTraceManager.get().removeByStopResource(resourceId);
        FTTraceManager.get().removeByAddResource(resourceId);
    }

    /**
     * Create view
     *
     * @param viewName view name
     * @param loadTime load time, nanosecond
     */
    void onCreateView(String viewName, long loadTime) {
        onCreateView(viewName, loadTime, 0);
    }

    void onCreateView(String viewName, long loadTime, long loadStartTime) {
        preActivityDuration.put(viewName, new ViewLoad(loadTime, loadStartTime));
    }

    /**
     * update current view
     */
    void updateLoadTime(long duration) {
        if (activeView != null) {
            activeView.setLoadTime(duration);
        } else {
            LogUtils.e(TAG, "updateLoadTime activeView null");
        }
    }

    /**
     * view start
     *
     * @param viewName current page name
     */
    void startView(String viewName) {
        startView(viewName, null);
    }

    /**
     * view start
     *
     * @param viewName current page name
     * @param property additional attribute parameters
     */
    void startView(String viewName, HashMap<String, Object> property) {
        startView(viewName, property, null, false);
    }

    String startView(String viewName, HashMap<String, Object> property, ViewTrackingType trackingType) {
        return startView(viewName, property, null, trackingType == ViewTrackingType.AUTOMATIC);
    }

    void startAutomaticView(Object owner, String viewName, HashMap<String, Object> property) {
        startView(viewName, property, owner, true);
    }

    void stopAutomaticView(Object owner) {
        if (automaticViewOwner != null && automaticViewOwner.get() == owner) stopView();
    }

    private String startView(String viewName, HashMap<String, Object> property, Object owner,
                             boolean automatic) {
        if (viewList.isEmpty() || !viewList.get(viewList.size() - 1).equals(viewName)) {
            viewList.add(viewName);
            if (viewList.size() > 2) {
                viewList.remove(0);
            }
        }

        checkSessionRefresh(false);
        closeSyntheticViews();
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean != null && !activeViewBean.isClose()) {
            activeViewBean.close();
            closeView(activeViewBean);
        }


        long loadTime = -1;
        ViewLoad preDuration = preActivityDuration.remove(viewName);
        if (preDuration != null && System.nanoTime() - preDuration.recordedAt >= MAX_RESTING_TIME) {
            preDuration = null;
        }
        if (preDuration != null) loadTime = preDuration.duration;
        String viewReferrer = getLastView();
        activeViewBean = newSessionView(viewName, viewReferrer, loadTime);
        if (preDuration != null && preDuration.duration > 0 && preDuration.start > 0
                && preDuration.start < activeViewBean.getStartTime()) {
            activeViewBean.appStateStart = preDuration.start;
        }
        automaticViewOwner = owner == null ? null : new WeakReference<>(owner);
        automaticView = automatic;
        activeView = activeViewBean;
        createNewView(activeViewBean, property);
        generateRumData();
//        lastUserActiveTime = activeView.getStartTime();
        return activeViewBean.getId();
    }

    /**
     * Get the previous page
     *
     * @return
     */
    String getLastView() {
        LogUtils.d(TAG, "getLastView:" + viewList);
        if (viewList.size() > 1) {
            String viewName = viewList.get(viewList.size() - 2);
            if (viewName != null) {
                return viewName;
            } else {
                return Constants.VIEW_NAME_ROOT;
            }
        } else {
            return Constants.VIEW_NAME_ROOT;
        }
    }

    /**
     * view end
     */
    void stopView() {
        stopView(null, null);
    }

    /**
     * view end
     *
     * @param property additional attribute parameters
     */
    void stopView(HashMap<String, Object> property, RunnerCompleteCallBack callBack) {
        stopView(activeView, property, callBack);
    }

    void stopViewById(String viewId, HashMap<String, Object> property) {
        ActiveViewBean view = activeView;
        if (view != null && view.getId().equals(viewId)) stopView(view, property, null);
    }

    private void stopView(ActiveViewBean activeViewBean, HashMap<String, Object> property,
                          RunnerCompleteCallBack callBack) {
        if (activeViewBean == null || activeViewBean.isClose()) {
            if (callBack != null) {
                callBack.onComplete();
            }
            return;
        }
        checkActionClose();
        if (property != null) {
            RUMCustomKeys.putUserProperties(activeViewBean.getProperty(), property);
        }
        FTMonitorManager.get().attachMonitorData(activeViewBean);
        activeViewBean.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
        activeViewBean.close();
        closeView(activeViewBean, callBack);
    }

    /**
     * Initialize action
     * <p>
     * Here startAction will first enter {@link com.ft.sdk.garble.db.FTSQL#FT_TABLE_ACTION},
     * then enter {@link com.ft.sdk.garble.db.FTSQL#FT_SYNC_DATA_FLAT_TABLE_NAME};
     * addAction will directly enter {@link com.ft.sdk.garble.db.FTSQL#FT_SYNC_DATA_FLAT_TABLE_NAME}
     *
     * @param activeActionBean current active operation
     */
    private void initAction(ActiveActionBean activeActionBean, boolean isAddAction) {
        final ActionBean bean = activeActionBean.convertToActionBean();
        increaseAction(bean.getViewId());
        if (isAddAction) {
            EventConsumerThreadPool.get().execute(new Runnable() {
                @Override
                public void run() {
                    insertAction(bean);
                }
            });
        } else {
            EventConsumerThreadPool.get().execute(new Runnable() {
                @Override
                public void run() {
                    FTDataStoreManager.get().initSumAction(bean);
                }
            });
        }


    }

    /**
     *
     * @param newView
     * @param property
     */
    private void createNewView(ActiveViewBean newView, HashMap<String, Object> property) {
        createNewView(newView, property, true);
    }

    private void createNewView(ActiveViewBean newView, HashMap<String, Object> property, boolean isPageView) {
        synchronized (timingViews) {
            timingViews.put(newView.getId(), newView);
            if (timingViews.size() > 4) {
                String oldest = timingViews.keySet().iterator().next();
                timingViews.remove(oldest);
                timingViewSummaries.remove(oldest);
            }
        }
        attachViewTiming(newView);
        newView.appStateProcess = appStateHistory().processToken;
        if (newView.appStateStart <= 0) newView.appStateStart = newView.getStartTime();
        ProcessRunIdentity processIdentity = ProcessRunIdentity.get();
        if (processIdentity != null) {
            newView.setProcessName(processIdentity.getProcessName());
            newView.setProcessRunId(processIdentity.getProcessRunId());
            newView.setProcessStartMs(processIdentity.getProcessStartMs());
        }
        if (property != null) {
            RUMCustomKeys.putUserProperties(newView.getProperty(), property);
        }
        newView.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
        newView.setCollectType(checkSessionWillCollect(newView.getSessionId()));
        if (isPageView) {
            FTMonitorManager.get().addMonitor(newView.getId());
            FTMonitorManager.get().attachMonitorData(newView);
        }
        initViewInCache(newView, isPageView);
        SessionReplayBridge.appendRumLinkKeysWithView(newView.getId(), property);
    }

    /**
     * Initialize view
     *
     * @param activeViewBean current active page
     * @param isPageView whether this is a navigation View rather than a synthetic context View
     */
    private void initViewInCache(ActiveViewBean activeViewBean, boolean isPageView) {
        final ViewBean bean = activeViewBean.convertToViewBean();
        final Object viewTimingEpoch = timingEpoch;
        final InteractionToNextViewMetric metric = interactionToNextViewMetric;
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                if (persistHistoricalAnrContext) {
                    FileHistoricalRumContextStore.get(
                            FTApplication.getApplication()).save(bean);
                }
                FTDataStoreManager.get().initSumView(bean);
                if (isPageView && !timingReleased && timingEpoch == viewTimingEpoch) {
                    // Synthetic launch/background contexts must not interrupt page navigation.
                    // Both View registration and accepted Action candidates share the event queue.
                    metric.viewCreated(bean.getId(), bean.getStartTimeNanoForDuration());
                    if (!timingReleased && timingEpoch == viewTimingEpoch) {
                        attachViewTiming(activeViewBean);
                        if (metric.resolve(bean.getId()) != null) generateRumData(true);
                    }
                }
            }
        });
    }

    /**
     * Increase Resource quantity
     * {@link Constants#FT_MEASUREMENT_RUM_ACTION} data increase {@link Constants#KEY_RUM_ACTION_RESOURCE_COUNT}
     * {@link Constants#FT_MEASUREMENT_RUM_VIEW} data increase {@link Constants#KEY_RUM_VIEW_ERROR_COUNT}
     *
     * @param viewId   view unique id
     * @param actionId action unique id
     */
    private void increaseResourceCount(final String viewId, final String actionId) {
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().increaseViewResource(viewId);
                FTDataStoreManager.get().increaseActionResource(actionId);
                FTRUMInnerManager.this.checkActionClose();
            }
        });

    }


    /**
     * Increase Error quantity
     * {@link Constants#FT_MEASUREMENT_RUM_ACTION} data increase {@link Constants#KEY_RUM_ACTION_ERROR_COUNT}
     * {@link Constants#FT_MEASUREMENT_RUM_VIEW} data increase {@link Constants#KEY_RUM_VIEW_ERROR_COUNT}
     *
     * @param tags
     */
    private void increaseError(HashMap<String, Object> tags) {

        final String actionId = HashMapUtils.getString(tags, Constants.KEY_RUM_ACTION_ID);
        final String viewId = HashMapUtils.getString(tags, Constants.KEY_RUM_VIEW_ID);
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().increaseActionError(actionId);
                FTDataStoreManager.get().increaseViewError(viewId);
                FTRUMInnerManager.this.checkActionClose();
            }
        });
    }

    /**
     * Add error information
     *
     * @param log       log
     * @param message   message
     * @param errorType error type
     * @param state     program running state
     */
    void addError(String log, String message, String errorType, AppState state) {
        addError(log, message, Utils.getCurrentNanoTime(), errorType, state, null);
    }


    /**
     * Add error information
     *
     * @param log       log
     * @param message   message
     * @param errorType error type
     * @param state     program running state
     * @param property  additional attribute parameters
     */
    void addError(String log, String message, String errorType, AppState state, HashMap<String, Object> property) {
        addError(log, message, Utils.getCurrentNanoTime(), errorType, state, property, null);
    }

    /**
     * Add error
     *
     * @param log       log
     * @param message   message
     * @param errorType error type
     * @param state     program running state
     * @param dateline  occurrence time, nanosecond
     * @param callBack  thread pool call back
     */
    void addError(String log, String message, long dateline, String errorType, AppState state, RunnerCompleteCallBack callBack) {
        addError(log, message, dateline, errorType, state, null, callBack);
    }

    /**
     * Add error
     *
     * @param log       log
     * @param message   message
     * @param errorType error type
     * @param state     program running state
     * @param dateline  occurrence time, nanosecond
     * @param callBack  thread pool call back
     */
    public void addError(String log, String message, long dateline, String errorType,
                         AppState state, HashMap<String, Object> property, RunnerCompleteCallBack callBack) {
        addErrorInternal(log, message, dateline, errorType, state, property, callBack,
                new HashMap<String, Object>(), false);
    }

    /**
     * Internal seam for automatically collected crash and ANR Errors.
     */
    void addAutomaticIssue(String log,
                           String message,
                           long dateline,
                           FTIssueCategory category,
                           String errorType,
                           AppState state,
                           boolean historical,
                           String threadName,
                           HashMap<String, Object> property,
                           RunnerCompleteCallBack callBack) {
        boolean watchdogAnr = !historical && category == FTIssueCategory.ANR
                && ErrorType.ANR_ERROR.toString().equals(errorType);
        if (watchdogAnr) {
            ActiveViewBean view = activeView;
            // Foreground recovery cannot make a background-origin probe eligible.
            // Synthetic fallback Views do not constitute an active page receiving the Error.
            if (state == AppState.BACKGROUND || ((view == null || view.isClose())
                    && FTActivityManager.get().getAppState() == AppState.BACKGROUND)) {
                if (callBack != null) {
                    callBack.onComplete();
                }
                return;
            }
        }
        FTIssueInfo issue = new FTIssueInfo(
                category,
                errorType,
                message,
                log == null ? "" : log,
                dateline,
                state.toString(),
                threadName,
                historical);
        HashMap<String, Object> additionalFields =
                issueFieldEnricher.provideAdditionalFields(issue);
        addErrorInternal(log, message, dateline, errorType, state, property, callBack,
                additionalFields, watchdogAnr);
    }

    /**
     * Enriches an ApplicationExitInfo ANR without attaching current-process RUM context.
     */
    @RestrictTo(RestrictTo.Scope.LIBRARY)
    public void enrichHistoricalAnrFields(String stack,
                                          long dateline,
                                          AppState state,
                                          HashMap<String, Object> tags,
                                          HashMap<String, Object> fields) {
        FTIssueInfo issue = createHistoricalAnrIssueInfo(stack, dateline, state);
        HashMap<String, Object> additionalFields =
                issueFieldEnricher.provideAdditionalFields(issue);
        issueFieldEnricher.mergeAdditionalFields(additionalFields, tags, fields,
                FTTrackInner.getInstance().getRUMReservedKeys());
    }

    static FTIssueInfo createHistoricalAnrIssueInfo(String stack,
                                                    long dateline,
                                                    AppState state) {
        return new FTIssueInfo(
                FTIssueCategory.ANR,
                ErrorType.ANR_CRASH.toString(),
                "android_anr",
                stack == null ? "" : stack,
                dateline,
                state.toString(),
                null,
                true);
    }

    private void addErrorInternal(String log,
                                  String message,
                                  long dateline,
                                  String errorType,
                                  AppState state,
                                  HashMap<String, Object> property,
                                  RunnerCompleteCallBack callBack,
                                  final HashMap<String, Object> additionalFields,
                                  boolean watchdogAnr) {

        try {
            boolean isPreCrash = property != null
                    && Boolean.TRUE.equals(property.get(FTExceptionHandler.IS_PRE_CRASH));
            boolean isCrashError = ErrorType.JAVA.toString().equals(errorType)
                    || ErrorType.NATIVE.toString().equals(errorType)
                    || ErrorType.ANR_CRASH.toString().equals(errorType);
            checkSessionRefresh(true);
            CollectType collectType = checkSessionWillCollect(sessionId);

            if (!isPreCrash) {
                //Exclude the scenario of reporting the last native crash error
                SyncTaskManager.get().setErrorTimeLine(dateline, activeView);

                if (activeView != null) {
                    if (activeView.isSessionReplayErrorSampled()) {
                        activeView.setHasReplay(true);
                    }
                }
            }
            final HashMap<String, Object> tags = FTRUMConfigManager.get().getRUMPublicDynamicTags();
            final HashMap<String, Object> fields = RUMCustomKeys.newMap();
            tags.put(Constants.KEY_RUM_ERROR_TYPE, errorType);
            tags.put(Constants.KEY_RUM_ERROR_SOURCE, ErrorSource.LOGGER.toString());
            tags.put(Constants.KEY_RUM_ERROR_SITUATION, state.toString());

            if (property != null) {
                RUMCustomKeys.putUserProperties(fields, property);
            }

            fields.put(Constants.KEY_RUM_ERROR_MESSAGE, message);
            fields.put(Constants.KEY_RUM_ERROR_STACK, log);
            if (isCrashError) {
                FTActivityManager.CrashFreeDuration crashFreeDuration =
                        FTActivityManager.get().getCrashFreeDuration(dateline, state, isPreCrash);
                fields.put(Constants.KEY_RUM_FOREGROUND_CRASH_FREE_DURATION, crashFreeDuration.foregroundDuration);
                fields.put(Constants.KEY_RUM_BACKGROUND_CRASH_FREE_DURATION, crashFreeDuration.backgroundDuration);
            }
            // Accepted watchdog events use current View routing and retain their onset situation.
            attachRUMRelative(tags, fields, true, watchdogAnr ? null : state, watchdogAnr);
            final String issueViewId = HashMapUtils.getString(
                    tags, Constants.KEY_RUM_VIEW_ID);

            EventConsumerThreadPool.get().execute(new Runnable() {
                @Override
                public void run() {
                    try {

                        //---- Get device information, resource time-consuming operation ----->
                        tags.put(Constants.KEY_DEVICE_LOCALE, Locale.getDefault());
                        tags.put(Constants.KEY_DEVICE_CARRIER, DeviceUtils.getCarrier(FTApplication.getApplication()));

                        if (FTMonitorManager.get().isErrorMonitorType(ErrorMonitorType.MEMORY)) {
                            double[] memory = DeviceUtils.getRamData(FTApplication.getApplication());
                            tags.put(Constants.KEY_MEMORY_TOTAL, memory[0] + "GB");
                            fields.put(Constants.KEY_MEMORY_USE, memory[1]);
                        }

                        if (FTMonitorManager.get().isErrorMonitorType(ErrorMonitorType.CPU)) {
                            fields.put(Constants.KEY_CPU_USE, DeviceUtils.getCpuUsage());
                        }
                        if (FTMonitorManager.get().isErrorMonitorType(ErrorMonitorType.BATTERY)) {
                            fields.put(Constants.KEY_BATTERY_USE, (float) BatteryUtils.getBatteryInfo(FTApplication.getApplication()).getUsage());

                        }
                        //<--------
                        issueFieldEnricher.mergeAdditionalFields(additionalFields, tags, fields,
                                FTTrackInner.getInstance().getRUMReservedKeys());
                        FTTrackInner.getInstance().rum(dateline, Constants.FT_MEASUREMENT_RUM_ERROR, tags, fields,
                                new RunnerCompleteCallBack() {
                                    @Override
                                    public void onComplete() {
                                        if (isCrashError && !isPreCrash) {
                                            FTActivityManager.get().resetCrashFreeDuration(dateline);
                                        }
                                        increaseError(tags);
                                        if (callBack != null) {
                                            // Java Crash, Native Crash need to record the crash status of the current state
                                            closeIssueView(issueViewId, callBack);
                                        }
                                    }
                                }, collectType);

                    } catch (Exception e) {
                        LogUtils.e(TAG, LogUtils.getStackTraceString(e));
                        if (callBack != null) {
                            callBack.onComplete();
                        }
                    }
                }
            });
            generateViewSum();

        } catch (Exception e) {
            LogUtils.e(TAG, LogUtils.getStackTraceString(e));
            if (callBack != null) {
                callBack.onComplete();
            }
        }
    }

    /**
     * Add long task
     *
     * @param log      log
     * @param duration duration, nanosecond
     */
    void addLongTask(String log, long duration, HashMap<String, Object> property) {
        long end = Utils.getCurrentNanoTime();
        addLongTask(log, duration, end - duration, false, property);
    }

    void addLongTask(String log, long duration, long startTime, boolean historical,
                     HashMap<String, Object> property) {
        try {
            checkSessionRefresh(true);
            CollectType type = checkSessionWillCollect(sessionId);
            HashMap<String, Object> tags = FTRUMConfigManager.get().getRUMPublicDynamicTags();
            HashMap<String, Object> fields = RUMCustomKeys.newMap();
            fields.put(Constants.KEY_RUM_LONG_TASK_DURATION, duration);
            fields.put(Constants.KEY_RUM_LONG_TASK_STACK, log);

            if (property != null) {
                RUMCustomKeys.putUserProperties(fields, property);
            }

            attachRUMRelative(tags, fields, true);

            fields.put(Constants.KEY_RUM_APP_STATE, historical ? AppStateHistory.UNKNOWN
                    : appStateHistory().during(startTime, duration));
            FTTrackInner.getInstance().rum(startTime,
                    Constants.FT_MEASUREMENT_RUM_LONG_TASK, tags, fields, null, type);
            increaseLongTask(tags, duration);
        } catch (Exception e) {
            LogUtils.e(TAG, LogUtils.getStackTraceString(e));
        }
    }

    /**
     * Add long task
     *
     * @param log      log
     * @param duration duration, nanosecond
     */
    void addLongTask(String log, long duration) {
        addLongTask(log, duration, null);
    }

    /** Accept OkHttp timing only for a request already registered by the interceptor. */
    void setOkHttpResourceNetState(String resourceId, NetStatusBean netStatusBean, long endTime) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean == null) return;
        // Response headers can arrive well before a slow body is consumed. Resolve
        // network settled time at the completion callback, before accepting the write.
        bean.endTimeNanoForDuration = Math.max(bean.endTimeNanoForDuration, endTime);
        setNetState(resourceId, netStatusBean);
    }

    /**
     * Transfer network connection indicator parameters
     *
     * @param resourceId    resource id
     * @param netStatusBean network status bean
     */
    void setNetState(String resourceId, NetStatusBean netStatusBean) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean == null) {
            LogUtils.e(TAG, "setNetState:" + resourceId + ",bean null");
            return;
        } else {
            LogUtils.d(TAG, "setNetState:" + resourceId);
        }
        if (netStatusBean.phaseTimingKnown) {
            bean.resourceDNS = netStatusBean.getDNSTime();
            bean.resourceDNSStart = netStatusBean.getDNSStartTime();
            bean.resourceSSL = netStatusBean.getSSLTime();
            bean.resourceSSLStart = netStatusBean.getSslStartTime();
            bean.resourceTCP = netStatusBean.getTcpTime();
            bean.resourceTCPStart = netStatusBean.getConnectStartTime();
            bean.resourceTrans = netStatusBean.getResponseTime();
            bean.resourceTTFB = netStatusBean.getTTFB();
            bean.resourceFirstByte = netStatusBean.getFirstByteTime();
            bean.resourceFirstByteStart = netStatusBean.getFirstByteStartTime();
            bean.resourceDownloadTime = netStatusBean.getDownloadTime();
            bean.resourceDownloadTimeStart = netStatusBean.getDownloadTimeStart();
        }
        long resourceLoad = netStatusBean.getHoleRequestTime();
        boolean networkInterval = resourceLoad > 0;
        if (resourceLoad <= 0 && bean.endTimeNanoForDuration > bean.startTimeNanoForDuration) {
            resourceLoad = bean.endTimeNanoForDuration - bean.startTimeNanoForDuration;
        }
        bean.resourceLoad = Math.max(0, resourceLoad);
        // Anchor duration to the original network clock, never to processing time.
        long clockStart = netStatusBean.callStartTime;
        bean.appStateStartTime = bean.startTime;
        if (networkInterval && clockStart >= 0) {
            bean.appStateStartTime = netStatusBean.callStartEpoch > 0
                    ? netStatusBean.callStartEpoch
                    : bean.startTime + (clockStart - bean.startTimeNanoForDuration);
        }
        bean.resourceHostIP = netStatusBean.resourceHostIP;
        bean.resourceResponseBodySize = netStatusBean.responseBodySize;
        bean.resourceRequestBodySize = netStatusBean.requestBodySize;
        bean.resourceConnectionReuse = netStatusBean.connectionReuse;
        bean.resourceConnectionReuseKnown = netStatusBean.connectionReuseKnown;
        bean.frozenAppState = appStateHistory().during(bean.appStateStartTime, bean.resourceLoad);
        bean.errorAppState = appStateHistory().at(EventAppState.end(bean.appStateStartTime, bean.resourceLoad));
        bean.netStateSet = true;
        checkToAddResource(resourceId, bean);
    }

    /**
     * Resource loading performance
     *
     * @param resourceId resource id
     */
    void putRUMResourcePerformance(final String resourceId) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean == null) {
            LogUtils.e(TAG, "putRUMResourcePerformance:" + resourceId + ",bean null");
            return;
        } else {
            LogUtils.d(TAG, "putRUMResourcePerformance:" + resourceId);
        }
        String actionId = bean.actionId;
        String viewId = bean.viewId;
        String actionName = bean.actionName;
        String viewName = bean.viewName;
        String viewReferrer = bean.viewReferrer;
        String sessionId = bean.sessionId;

        CollectType collectType = checkSessionWillCollect(bean.sessionId);
        boolean networkError = bean.resourceStatus >= HttpsURLConnection.HTTP_BAD_REQUEST
                || ((bean.resourceStatus == 0 || bean.forceNetworkError) && !Utils.isNullOrEmpty(bean.errorStack));
        final long resourceEnd = bean.endTimeNanoForDuration;
        RUMWriteResultCallback timingCallback = new RUMWriteResultCallback() {
            private int remainingWrites = networkError ? 2 : 1;
            private boolean completed;

            @Override public synchronized void onResult(boolean stored) {
                if (completed || timingReleased) return;
                if (--remainingWrites > 0 && !stored) return;
                completed = true;
                if (bean.networkSettledMetric != null) {
                    Long end = stored && resourceEnd != -1 ? resourceEnd : null;
                    if (bean.networkSettledMetric.resourceFinished(resourceId, end)) generateRumData(true);
                }
            }
        };

        int unscheduledWrites = networkError ? 2 : 1;
        try {
            HashMap<String, Object> tags = FTRUMConfigManager.get().getRUMPublicDynamicTags();

            tags.put(Constants.KEY_RUM_ACTION_ID, actionId);
            tags.put(Constants.KEY_RUM_ACTION_NAME, actionName);
            tags.put(Constants.KEY_RUM_VIEW_ID, viewId);
            tags.put(Constants.KEY_RUM_VIEW_NAME, viewName);
            tags.put(Constants.KEY_RUM_VIEW_REFERRER, viewReferrer);
            tags.put(Constants.KEY_RUM_SESSION_ID, sessionId);

            HashMap<String, Object> fields = RUMCustomKeys.copy(bean.property);
            fields.put(Constants.KEY_RUM_SESSION_START_REASON, bean.sessionStartReason);
            fields.put(Constants.KEY_RUM_APP_STATE,
                    bean.frozenAppState);

            tags.put(Constants.KEY_RUM_RESOURCE_URL_HOST, bean.urlHost);

            tags.put(Constants.KEY_RUM_RESOURCE_TYPE, bean.resourceType);
            if (!Utils.isNullOrEmpty(bean.resourceWebSocketCollectionLevel)) {
                tags.put(Constants.KEY_RUM_RESOURCE_WEBSOCKET_COLLECTION_LEVEL,
                        bean.resourceWebSocketCollectionLevel);
            }
            if (!Utils.isNullOrEmpty(bean.resourceWebSocketHandshakeState)) {
                tags.put(Constants.KEY_RUM_RESOURCE_WEBSOCKET_HANDSHAKE_STATE,
                        bean.resourceWebSocketHandshakeState);
            }
            tags.put(Constants.KEY_RUM_RESPONSE_CONNECTION, bean.responseConnection);
            tags.put(Constants.KEY_RUM_RESPONSE_CONTENT_TYPE, bean.responseContentType);
            tags.put(Constants.KEY_RUM_RESPONSE_CONTENT_ENCODING, bean.responseContentEncoding);
            tags.put(Constants.KEY_RUM_RESOURCE_METHOD, bean.resourceMethod);
            tags.put(Constants.KEY_RUM_RESOURCE_TRACE_ID, bean.traceId);
            tags.put(Constants.KEY_RUM_RESOURCE_SPAN_ID, bean.spanId);
            if (bean.hasSessionReplay) {
                fields.put(Constants.KEY_HAS_REPLAY, true);
            }

            int resourceStatus = bean.resourceStatus;
            String resourceStatusGroup = "";
            tags.put(Constants.KEY_RUM_RESOURCE_STATUS, resourceStatus);
            if (resourceStatus > 0) {
                long statusGroupPrefix = bean.resourceStatus / 100;
                resourceStatusGroup = statusGroupPrefix + "xx";
                tags.put(Constants.KEY_RUM_RESOURCE_STATUS_GROUP, resourceStatusGroup);
            }

            long resourceSize = bean.resourceResponseBodySize + (bean.responseHeader == null ?
                    0 : bean.responseHeader.length());
            if (bean.enableResourceSize && resourceSize > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_SIZE, resourceSize);
            }

            long requestSize = bean.resourceRequestBodySize + (bean.requestHeader == null ?
                    0 : bean.requestHeader.length());
            if (requestSize > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_REQUEST_SIZE, requestSize);
            }

            if (bean.resourceLoad > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_DURATION, bean.resourceLoad);
            }

            fields.put(Constants.KEY_RUM_NETWORK_AVAILABLE, bean.networkAvailable);
            if (bean.networkValidated != null) {
                fields.put(Constants.KEY_RUM_NETWORK_VALIDATED, bean.networkValidated);
            }
            if (bean.networkDownlinkKbps != null) {
                fields.put(Constants.KEY_RUM_NETWORK_DOWNLINK_KBPS, bean.networkDownlinkKbps);
            }
            if (bean.networkUplinkKbps != null) {
                fields.put(Constants.KEY_RUM_NETWORK_UPLINK_KBPS, bean.networkUplinkKbps);
            }
            if (bean.networkSignalStrength != null) {
                fields.put(Constants.KEY_RUM_NETWORK_SIGNAL_STRENGTH, bean.networkSignalStrength);
            }

            if (bean.resourceDNS > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_DNS, bean.resourceDNS);
                HashMap<String, Object> map = new HashMap<>();
                map.put("start", bean.resourceDNSStart);
                map.put("duration", bean.resourceDNS);
                fields.put(Constants.KEY_RUM_RESOURCE_DNS_TIME, Utils.hashMapObjectToJson(map));
            }
            if (bean.resourceTCP > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_TCP, bean.resourceTCP);
                HashMap<String, Object> map = new HashMap<>();
                map.put("start", bean.resourceTCPStart);
                map.put("duration", bean.resourceTCP);
                fields.put(Constants.KEY_RUM_RESOURCE_CONNECT_TIME, Utils.hashMapObjectToJson(map));
            }
            if (bean.resourceSSL > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_SSL, bean.resourceSSL);
                HashMap<String, Object> map = new HashMap<>();
                map.put("start", bean.resourceSSLStart);
                map.put("duration", bean.resourceSSL);
                fields.put(Constants.KEY_RUM_RESOURCE_SSL_TIME, Utils.hashMapObjectToJson(map));
            }
            if (bean.resourceTTFB > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_TTFB, bean.resourceTTFB);
            }

            if (bean.resourceTrans > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_TRANS, bean.resourceTrans);
            }

            if (bean.resourceFirstByte > 0) {
                fields.put(Constants.KEY_RUM_RESOURCE_FIRST_BYTE, bean.resourceFirstByte);
                HashMap<String, Object> map = new HashMap<>();
                map.put("start", bean.resourceFirstByteStart);
                map.put("duration", bean.resourceFirstByte);
                fields.put(Constants.KEY_RUM_RESOURCE_FIRST_BYTE_TIME, Utils.hashMapObjectToJson(map));
            }

            if (bean.resourceDownloadTime > 0) {
                HashMap<String, Object> map = new HashMap<>();
                map.put("start", bean.resourceDownloadTimeStart);
                map.put("duration", bean.resourceDownloadTime);
                fields.put(Constants.KEY_RUM_DOWNLOAD_TIME, Utils.hashMapObjectToJson(map));
            }
            String urlPath = bean.urlPath;
            String urlPathGroup = "";

            if (!urlPath.isEmpty()) {
                urlPathGroup = urlPath.replaceAll("\\/([^\\/]*)\\d([^\\/]*)", "/?");
                tags.put(Constants.KEY_RUM_RESOURCE_URL_PATH, urlPath);
                tags.put(Constants.KEY_RUM_RESOURCE_URL_PATH_GROUP, urlPathGroup);
            }

            if (!Utils.isNullOrEmpty(bean.resourceHostIP)) {
                tags.put(Constants.KEY_RUM_RESOURCE_HOST_IP, bean.resourceHostIP);
            }
            tags.put(Constants.KEY_RUM_RESOURCE_ID, bean.id);
            tags.put(Constants.KEY_RUM_RESOURCE_URL, bean.url);

            fields.put(Constants.KEY_RUM_REQUEST_HEADER, bean.requestHeader);
            if (!Utils.isNullOrEmpty(bean.resourceProtocol)) {
                fields.put(Constants.KEY_RUM_RESOURCE_HTTP_PROTOCOL, bean.resourceProtocol);
            }
            if (bean.resourceConnectionReuseKnown) {
                fields.put(Constants.KEY_RUM_RESOURCE_CONNECTION_REUSE, bean.resourceConnectionReuse);
            }
            fields.put(Constants.KEY_RUM_RESPONSE_HEADER, bean.responseHeader);


            FTTrackInner.getInstance().rum(bean.startTime,
                    Constants.FT_MEASUREMENT_RUM_RESOURCE, tags, fields, timingCallback, collectType, bean.visitorId);
            unscheduledWrites--;

            long time = EventAppState.end(bean.appStateStartTime, bean.resourceLoad);
            if (time <= 0) time = bean.startTime;

            if (networkError) {
                SyncTaskManager.get().setErrorTimeLine(time, activeView);

                HashMap<String, Object> errorTags = FTRUMConfigManager.get().getRUMPublicDynamicTags();
                HashMap<String, Object> errorField = new HashMap<>();
                errorField.put(Constants.KEY_RUM_SESSION_START_REASON, bean.sessionStartReason);
                errorTags.put(Constants.KEY_RUM_ERROR_TYPE, ErrorType.NETWORK.toString());
                errorTags.put(Constants.KEY_RUM_ERROR_SOURCE, ErrorSource.NETWORK.toString());
                errorTags.put(Constants.KEY_RUM_ERROR_SITUATION, EventAppState.toLegacy(bean.errorAppState).toString());
                errorTags.put(Constants.KEY_RUM_ACTION_ID, actionId);
                errorTags.put(Constants.KEY_RUM_ACTION_NAME, actionName);
                errorTags.put(Constants.KEY_RUM_VIEW_ID, viewId);
                errorTags.put(Constants.KEY_RUM_VIEW_NAME, viewName);
                errorTags.put(Constants.KEY_RUM_VIEW_REFERRER, viewReferrer);
                errorTags.put(Constants.KEY_RUM_SESSION_ID, sessionId);

                errorTags.put(Constants.KEY_RUM_RESOURCE_STATUS, resourceStatus);
                if (resourceStatus > 0) {
                    errorTags.put(Constants.KEY_RUM_RESOURCE_STATUS_GROUP, resourceStatusGroup);
                }
                errorTags.put(Constants.KEY_RUM_RESOURCE_ID, bean.id);
                errorTags.put(Constants.KEY_RUM_RESOURCE_URL, bean.url);
                errorTags.put(Constants.KEY_RUM_RESOURCE_URL_HOST, bean.urlHost);
                errorTags.put(Constants.KEY_RUM_RESOURCE_METHOD, bean.resourceMethod);
                if (!Utils.isNullOrEmpty(bean.resourceWebSocketCollectionLevel)) {
                    errorTags.put(Constants.KEY_RUM_RESOURCE_TYPE, bean.resourceType);
                    errorTags.put(Constants.KEY_RUM_RESOURCE_WEBSOCKET_COLLECTION_LEVEL,
                            bean.resourceWebSocketCollectionLevel);
                }
                if (!Utils.isNullOrEmpty(bean.resourceWebSocketHandshakeState)) {
                    errorTags.put(Constants.KEY_RUM_RESOURCE_WEBSOCKET_HANDSHAKE_STATE,
                            bean.resourceWebSocketHandshakeState);
                }

                if (!urlPath.isEmpty()) {
                    errorTags.put(Constants.KEY_RUM_RESOURCE_URL_PATH, urlPath);
                    errorTags.put(Constants.KEY_RUM_RESOURCE_URL_PATH_GROUP, urlPathGroup);
                }
                String localErrorMsg = Utils.isNullOrEmpty(bean.errorMsg) ? "" : ":" + bean.errorMsg;
                String errorMsg = "[" + bean.resourceStatus + localErrorMsg + "]" + "[" + bean.url + "]";

                errorField.put(Constants.KEY_RUM_ERROR_MESSAGE, errorMsg);
                errorField.put(Constants.KEY_RUM_ERROR_STACK, bean.errorStack);

                FTTrackInner.getInstance().rum(bean.startTime, Constants.FT_MEASUREMENT_RUM_ERROR, errorTags, errorField, new RUMWriteResultCallback() {
                    @Override public void onResult(boolean stored) {
                        timingCallback.onResult(stored);
                    }
                    @Override public void onComplete() {
                        increaseError(tags);
                    }
                }, collectType, bean.visitorId);
                unscheduledWrites--;
            }
        } catch (Exception e) {
            while (unscheduledWrites-- > 0) timingCallback.onResult(false);
            LogUtils.e(TAG, LogUtils.getStackTraceString(e));
        }

        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                LogUtils.d(TAG, "final remove id:" + resourceId);
                resourceBeanMap.remove(resourceId);
                FTTraceManager.get().removeByAddResource(resourceId);
            }
        });
    }

    /**
     * Set network transmission content
     *
     * @param resourceId    resource id
     * @param params
     * @param netStatusBean
     */
    public void addResource(String resourceId, ResourceParams params, NetStatusBean netStatusBean) {
        setTransformContent(resourceId, params, false);
        setNetState(resourceId, netStatusBean);
    }

    void setResourceVisitorId(String resourceId, String visitorId) {
        ResourceBean bean = resourceBeanMap.get(resourceId);
        if (bean != null) bean.visitorId = visitorId;
    }

    /**
     * Set network transmission content
     *
     * @param resourceId resource id
     * @param params
     */
    void setTransformContent(String resourceId, ResourceParams params, boolean reRegenerate) {

        FTTraceInterceptor.TraceRUMLinkable handler = FTTraceManager.get().getHandler(resourceId);
        String spanId = "";
        String traceId = "";
        if (handler != null) {
            spanId = handler.getSpanID();
            traceId = handler.getTraceID();
        }
//        else {
//            LogUtils.e(TAG, "setTransformContent trace null");
//        }

        ResourceBean bean = resourceBeanMap.get(resourceId);

        if (bean == null) {
            LogUtils.e(TAG, "setTransformContent bean null");
            return;
        }

//        if (params.resourceStatus < HttpsURLConnection.HTTP_OK) {
//            LogUtils.d(TAG, "setTransformContent code < 200");
//            return;
//        }
        try {
            URL url = Utils.parseFromUrl(params.url);
            bean.url = params.url;
            if (!reRegenerate) {
                bean.id = resourceId;
            } else {
                bean.id = Utils.randomUUID();
            }
            bean.urlHost = url.getHost();
            bean.urlPath = url.getPath();
            bean.resourceUrlQuery = url.getQuery();

        } catch (MalformedURLException | URISyntaxException e) {
            LogUtils.e(TAG, LogUtils.getStackTraceString(e));
        }

        bean.requestHeader = params.requestHeader;
        bean.responseHeader = params.responseHeader;
        bean.responseContentType = params.responseContentType;
        bean.responseConnection = params.responseConnection;
        bean.resourceMethod = params.resourceMethod;
        bean.resourceProtocol = params.resourceProtocol;
        bean.responseContentEncoding = params.responseContentEncoding;
        bean.resourceType = Utils.isNullOrEmpty(params.resourceType)
                ? ResourceType.fromMimeType(params.responseContentType).getValue()
                : params.resourceType;
        bean.resourceWebSocketCollectionLevel = params.resourceWebSocketCollectionLevel;
        bean.resourceWebSocketHandshakeState = params.resourceWebSocketHandshakeState;
        bean.enableResourceSize = params.enableResourceSize;
        bean.forceNetworkError = params.forceNetworkError;
        bean.resourceStatus = params.resourceStatus;
        if (bean.resourceStatus >= HttpsURLConnection.HTTP_BAD_REQUEST) {
            bean.errorStack = params.responseBody == null ? "" : params.responseBody;
        } else if ((bean.resourceStatus == 0 || bean.forceNetworkError)
                && !Utils.isNullOrEmpty(params.requestErrorStack)) {
            bean.errorStack = params.requestErrorStack;
            bean.errorMsg = params.requestErrorMsg;
        }

        if (params.property != null) {
            RUMCustomKeys.putUserProperties(bean.property, params.property);
        }

        if (FTTraceConfigManager.get().isEnableLinkRUMData()) {
            bean.traceId = traceId;
            bean.spanId = spanId;
        }
        bean.contentSet = true;
        checkToAddResource(resourceId, bean);
    }


    /**
     * LongTask increase
     * {@link Constants#KEY_RUM_ACTION_LONG_TASK_COUNT}
     * {@link Constants#KEY_RUM_VIEW_LONG_TASK_COUNT}
     *
     * @param tags rum globalContext
     */
    private void increaseLongTask(HashMap<String, Object> tags, final long duration) {
        final String actionId = HashMapUtils.getString(tags, Constants.KEY_RUM_ACTION_ID);
        final String viewId = HashMapUtils.getString(tags, Constants.KEY_RUM_VIEW_ID);
        final ActiveViewBean viewBean = findCurrentViewById(viewId);
        if (viewBean != null) {
            viewBean.addLongTaskDuration(duration);
        }
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().increaseActionLongTask(actionId);
                FTDataStoreManager.get().increaseViewLongTask(viewId);
                if (viewBean != null) {
                    FTDataStoreManager.get().updateViewExtraAttr(viewId, viewBean.getAttrJsonString());
                }
                FTDataStoreManager.get().updateViewUpdateTime(viewId, System.currentTimeMillis());
                FTRUMInnerManager.this.checkActionClose();
                generateRumData();

            }
        });
    }

    /**
     * action quantity increase
     * {@link Constants#KEY_RUM_VIEW_ACTION_COUNT}
     *
     * @param viewId
     */
    private void increaseAction(final String viewId) {
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().increaseViewAction(viewId);

            }
        });

    }

    private ActiveViewBean findCurrentViewById(String viewId) {
        if (viewId == null) {
            return null;
        }
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean != null && activeViewBean.getId().equals(viewId)) {
            return activeViewBean;
        }
        for (ActiveViewBean syntheticView : syntheticViewMap.values()) {
            if (syntheticView != null && syntheticView.getId().equals(viewId)) {
                return syntheticView;
            }
        }
        return null;
    }

    private void closeIssueView(String viewId, RunnerCompleteCallBack callBack) {
        ActiveViewBean viewBean = findCurrentViewById(viewId);
        if (viewBean == null || viewBean.isClose()) {
            closeActiveIssueView(callBack);
            return;
        }
        if (viewBean == activeView) {
            stopView(null, callBack);
            return;
        }
        checkActionClose();
        viewBean.setTags(FTRUMConfigManager.get().getRUMPublicDynamicTags());
        viewBean.close();
        closeView(viewBean, new RunnerCompleteCallBack() {
            @Override
            public void onComplete() {
                closeActiveIssueView(callBack);
            }
        });
    }

    private void closeActiveIssueView(RunnerCompleteCallBack callBack) {
        ActiveViewBean viewBean = activeView;
        if (viewBean != null && !viewBean.isClose()) {
            stopView(null, callBack);
        } else {
            callBack.onComplete();
        }
    }

    private void closeView(ActiveViewBean activeViewBean) {
        closeView(activeViewBean, null);
    }

    /**
     * Close View, calculate {@link ViewBean#timeSpent},{@link ViewBean#isClose} to true, and update
     * {@link FTSQL#RUM_DATA_UPDATE_TIME}
     *
     * @param activeViewBean
     * @param callBack
     */
    private void closeView(ActiveViewBean activeViewBean, RunnerCompleteCallBack callBack) {
        activeViewBean.networkSettledMetric.stop();
        attachViewTiming(activeViewBean);
        if (automaticView && activeView == activeViewBean) {
            ActiveActionBean action = activeAction;
            if (action != null && !action.isClose() && activeViewBean.getId().equals(action.getViewId())) {
                action.setDuration(Math.max(0, activeViewBean.getStartTime()
                        + activeViewBean.getTimeSpent() - action.getStartTime()));
                action.setClose(true);
                closeAction(action, true);
            }
        }
        activeViewBean.closedAppState = appStateHistory().processToken.equals(activeViewBean.appStateProcess)
                ? appStateHistory().between(activeViewBean.appStateStart,
                        activeViewBean.getStartTime() + activeViewBean.getTimeSpent())
                : AppStateHistory.UNKNOWN;
        FTMonitorManager.get().removeMonitor(activeViewBean.getId());
        final ViewBean viewBean = activeViewBean.convertToViewBean();
        final String viewId = viewBean.getId();
        final long timeSpent = viewBean.getTimeSpent();
        final long loadTIme = viewBean.getLoadTime();
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                if (persistHistoricalAnrContext) {
                    FileHistoricalRumContextStore.get(
                            FTApplication.getApplication()).save(viewBean);
                }
                FTDataStoreManager.get().closeView(viewId, loadTIme, timeSpent, viewBean.getAttrJsonString());
                FTDataStoreManager.get().updateViewUpdateTime(viewId, System.currentTimeMillis());
                if (callBack != null) {
                    callBack.onComplete();
                }
                generateRumData(true); // Force generate data when closing view
            }
        });
    }

    /**
     * Attach View long task rate: total long task duration / View duration.
     *
     * @param bean   view summary data
     * @param fields upload fields
     */
    private void attachViewLongTaskRate(ViewBean bean, HashMap<String, Object> fields) {
        ActiveViewBean activeViewBean = activeView;
        ViewBean targetBean = activeViewBean != null && activeViewBean.getId().equals(bean.getId())
                ? activeViewBean
                : bean;
        long viewDuration = targetBean.isClose()
                ? targetBean.getTimeSpent()
                : System.nanoTime() - targetBean.getStartTimeNanoForDuration();
        long longTaskDuration = targetBean.getLongTaskDuration();
        if (viewDuration > 0 && longTaskDuration > 0) {
            double longTaskRate = (double) longTaskDuration / (double) viewDuration;
            fields.put(Constants.KEY_RUM_VIEW_LONG_TASK_RATE, Math.min(longTaskRate, 1d));
        }
    }

    /**
     * Close Action, calculate {@link ActionBean#duration},{@link ActionBean#isClose} to true
     *
     * @param bean  active action bean
     * @param force force close
     */
    private void closeAction(ActiveActionBean bean, final boolean force) {
        if (bean.summaryGenerated) return;
        final String actionId = bean.getId();
        if (bean.frozenAppState == null) {
            bean.frozenAppState = appStateHistory().during(bean.getStartTime(), bean.getDuration());
        }
        closingActions.put(actionId, bean);
        final long duration = bean.getDuration();
        final String attr = bean.getAttrJsonString();
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                if (bean.summaryGenerated) return;
                FTDataStoreManager.get().updateActionExtraAttr(actionId, attr);
                FTDataStoreManager.get().closeAction(actionId, duration, force);
                generateRumData(true);
            }
        });
    }


    public String getViewId() {
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean == null) {
            return null;
        }
        return activeViewBean.getId();
    }

    private boolean viewHasReplay() {
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean == null) {
            return false;
        }
        return activeViewBean.isHasReplay();
    }

    String getViewName() {
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean == null) {
            return null;
        }
        return activeViewBean.getViewName();
    }

    private String getViewReferrer() {
        ActiveViewBean activeViewBean = activeView;
        if (activeViewBean == null) {
            return null;
        }
        return activeViewBean.getViewReferrer();
    }

    private String getActionName() {
        ActiveActionBean actionBean = activeAction;
        return actionBean == null ? null : actionBean.getActionName();
    }

    /**
     * Set RUM global view session action related data
     *
     * @param bean
     */
    private void attachRUMRelativeForResource(ResourceBean bean) {
        RUMViewContext viewContext = resolveRUMViewContext();
        bean.viewId = viewContext.viewId;
        bean.viewName = viewContext.viewName;
        bean.viewReferrer = viewContext.viewReferrer;
        SessionSnapshot session = sessionSnapshot();
        bean.sessionId = session.id;
        bean.sessionStartReason = session.reason;
        if (viewContext.hasReplay) {
            bean.hasSessionReplay = true;
        }
        ActiveActionBean actionBean = activeAction;
        if (shouldAttachAction(actionBean, viewContext)) {
            bean.actionId = getActionId();
            bean.actionName = getActionName();
        }
    }

    /**
     * Add interface RUM related interface properties
     *
     * @param tags
     * @param withAction
     */
    void attachRUMRelative(HashMap<String, Object> tags, HashMap<String, Object> fields, boolean withAction) {
        attachRUMRelative(tags, fields, withAction, null);
    }

    void attachRUMRelative(HashMap<String, Object> tags, HashMap<String, Object> fields,
                           boolean withAction, AppState state) {
        attachRUMRelative(tags, fields, withAction, state, false);
    }

    private void attachRUMRelative(HashMap<String, Object> tags, HashMap<String, Object> fields,
                                  boolean withAction, AppState state, boolean preferActiveView) {
        RUMViewContext viewContext = resolveRUMViewContext(state, preferActiveView);
        tags.put(Constants.KEY_RUM_VIEW_ID, viewContext.viewId);
        tags.put(Constants.KEY_RUM_VIEW_NAME, viewContext.viewName);
        tags.put(Constants.KEY_RUM_VIEW_REFERRER, viewContext.viewReferrer);
        SessionSnapshot session = sessionSnapshot();
        tags.put(Constants.KEY_RUM_SESSION_ID, session.id);
        fields.put(Constants.KEY_RUM_SESSION_START_REASON, session.reason);
        if (withAction) {
            ActiveActionBean actionBean = activeAction;
            if (shouldAttachAction(actionBean, viewContext)) {
                tags.put(Constants.KEY_RUM_ACTION_ID, getActionId());
                tags.put(Constants.KEY_RUM_ACTION_NAME, getActionName());
            }
        }

        if (viewContext.hasReplay) {
            fields.put(Constants.KEY_HAS_REPLAY, true);
        }
    }

    private boolean shouldAttachAction(ActiveActionBean actionBean, RUMViewContext viewContext) {
        return actionBean != null
                && !actionBean.isClose()
                && viewContext.viewId != null
                && viewContext.viewId.equals(actionBean.getViewId());
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private final Runnable mActionRecheckRunner = new Runnable() {
        @Override
        public void run() {
            FTRUMInnerManager.this.checkActionClose();
        }
    };


    private static final int LIMIT_SIZE = 50;
    private volatile long lastGenerateTime = 0;
    private static final long GENERATE_DEBOUNCE_DELAY = 200; // 200ms debounce delay
    private final Object generateLock = new Object();

    private void generateRumData() {
        generateRumData(false);
    }

    /**
     * Generate RUM data with optional force flag
     *
     * @param force if true, bypass debounce mechanism and generate immediately
     */
    private void generateRumData(boolean force) {
        // Use debounce mechanism to avoid too frequent refresh
        long currentTime = System.currentTimeMillis();
        if (!force) {
            synchronized (generateLock) {
                if (currentTime - lastGenerateTime < GENERATE_DEBOUNCE_DELAY) {
                    return; // Return directly if within debounce time
                }
                lastGenerateTime = currentTime;
            }
        }

        // Execute directly using thread pool, no longer using Handler
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                try {
                    FTRUMInnerManager.this.generateActionSum();
                    FTRUMInnerManager.this.generateViewSum();
                } catch (Exception e) {
                    LogUtils.e(TAG, LogUtils.getStackTraceString(e));
                }
            }
        });
    }

    /**
     * @throws JSONException
     */
    private void generateActionSum() throws JSONException {
        ArrayList<ActionBean> beans;
        do {

            beans = FTDataStoreManager.get().querySumAction(LIMIT_SIZE);
            ArrayList<String> deleteIds = new ArrayList<>();
            for (ActionBean bean : beans) {
                ActiveActionBean closingAction = closingActions.remove(bean.getId());
                if (closingAction != null) closingAction.summaryGenerated = true;
                insertAction(bean);
                deleteIds.add(bean.getId());
                // Log all "back" actions, use error level if duration > 5 seconds
//                if ("back".equals(bean.getActionName())) {
//                    long duration = bean.getDuration();
//                    double durationMs = duration / 1000000.0;
//                    String logMessage = "Action -> action_name: back, duration: " + durationMs + " ms, action_id: " + bean.getId();
//
//                    if (duration > 5000000000L) {
//                        LogUtils.e(TAG, logMessage);
//                    } else {
//                        LogUtils.d(TAG, logMessage);
//                    }
//                }
            }
            FTDataStoreManager.get().cleanCloseActionData(deleteIds.toArray(new String[0]));
        } while (beans.size() >= LIMIT_SIZE);
    }

    private void insertAction(ActionBean bean) {
        HashMap<String, Object> tags = bean.getTags();
        tags.put(Constants.KEY_RUM_VIEW_NAME, bean.getViewName());
        tags.put(Constants.KEY_RUM_VIEW_REFERRER, bean.getViewReferrer());
        tags.put(Constants.KEY_RUM_VIEW_ID, bean.getViewId());
        tags.put(Constants.KEY_RUM_ACTION_NAME, bean.getActionName());
        tags.put(Constants.KEY_RUM_ACTION_ID, bean.getId());
        tags.put(Constants.KEY_RUM_ACTION_TYPE, bean.getActionType());
        tags.put(Constants.KEY_RUM_SESSION_ID, bean.getSessionId());

        HashMap<String, Object> fields = RUMCustomKeys.copy(bean.getProperty());
        fields.put(Constants.KEY_RUM_SESSION_START_REASON, bean.getSessionStartReason());
        fields.put(Constants.KEY_RUM_ACTION_LONG_TASK_COUNT, bean.getLongTaskCount());
        fields.put(Constants.KEY_RUM_ACTION_RESOURCE_COUNT, bean.getResourceCount());
        fields.put(Constants.KEY_RUM_ACTION_ERROR_COUNT, bean.getErrorCount());
        fields.put(Constants.KEY_RUM_ACTION_DURATION, bean.getDuration());
        fields.put(Constants.KEY_RUM_APP_STATE, bean.frozenAppState == null
                ? AppStateHistory.UNKNOWN : bean.frozenAppState);
        if (bean.isHasReplay()) {
            fields.put(Constants.KEY_HAS_REPLAY, true);
        }

        final Object actionTimingEpoch = timingEpoch;
        final InteractionToNextViewMetric metric = interactionToNextViewMetric;
        FTTrackInner.getInstance().rum(bean.getStartTime(),
                Constants.FT_MEASUREMENT_RUM_ACTION, tags, fields, new RUMWriteResultCallback() {
                    @Override public void onResult(boolean stored) {
                        if (!stored || timingReleased || timingEpoch != actionTimingEpoch) return;
                        EventConsumerThreadPool.get().execute(() -> {
                            if (timingReleased || timingEpoch != actionTimingEpoch
                                    || timingView(bean.getViewId()) == null) return;
                            if (!metric.actionStored(bean.getViewId(), bean.getActionType(),
                                    bean.getInteractionTimeNano())) return;
                            if (timingReleased || timingEpoch != actionTimingEpoch) return;
                            ArrayList<ViewBean> closedSummaries = new ArrayList<>();
                            synchronized (timingViews) {
                                for (ViewBean summary : timingViewSummaries.values()) {
                                    if (summary.isClose() && !java.util.Objects.equals(summary.interactionToNextViewTime,
                                            metric.resolve(summary.getId()))) {
                                        closedSummaries.add(summary);
                                    }
                                }
                            }
                            // A fast navigation can close and remove the new View's aggregate before
                            // the previous Action write completes. Reuse its final counts and duration.
                            for (ViewBean summary : closedSummaries) {
                                summary.setViewUpdateTime(summary.getViewUpdateTime() + 1);
                                writeViewSummary(summary);
                            }
                            generateRumData(true);
                        });
                    }
                }, bean.getCollectType());
    }

    String viewAppState(ViewBean bean, long observationTime) {
        if (bean.isClose()) return bean.closedAppState;
        if (!appStateHistory().processToken.equals(bean.appStateProcess)) return AppStateHistory.UNKNOWN;
        return appStateHistory().between(bean.appStateStart, observationTime);
    }

    private void generateViewSum() throws JSONException {
        ArrayList<ViewBean> beans;
        do {
            beans = FTDataStoreManager.get().querySumView(LIMIT_SIZE);
            for (ViewBean bean : beans) {
                writeViewSummary(bean);
            }

            FTDataStoreManager.get().cleanCloseViewData();
        } while (beans.size() >= LIMIT_SIZE);
    }

    private void writeViewSummary(ViewBean bean) {
        Long previousNetwork = bean.networkSettledTime;
        Long previousInteraction = bean.interactionToNextViewTime;
        attachViewTiming(bean);
        if (!java.util.Objects.equals(previousNetwork, bean.networkSettledTime)
                || !java.util.Objects.equals(previousInteraction, bean.interactionToNextViewTime)) {
            FTDataStoreManager.get().updateViewExtraAttr(bean.getId(), bean.getAttrJsonString());
        }
        synchronized (timingViews) {
            if (timingViews.containsKey(bean.getId())) timingViewSummaries.put(bean.getId(), bean);
        }
        HashMap<String, Object> tags = bean.getTags();
        tags.put(Constants.KEY_RUM_SESSION_ID, bean.getSessionId());
        tags.put(Constants.KEY_RUM_VIEW_NAME, bean.getViewName());
        tags.put(Constants.KEY_RUM_VIEW_REFERRER, bean.getViewReferrer());
        tags.put(Constants.KEY_RUM_VIEW_ID, bean.getId());

        HashMap<String, Object> fields = RUMCustomKeys.copy(bean.getProperty());
        fields.put(Constants.KEY_RUM_SESSION_START_REASON, bean.getSessionStartReason());
        fields.put(Constants.KEY_RUM_APP_STATE, viewAppState(bean, Utils.getCurrentNanoTime()));
        if (bean.isHasReplay()) {
            fields.put(Constants.KEY_HAS_REPLAY, true);
        }
        if (bean.isSessionReplayErrorSampled()) {
            fields.put(Constants.KEY_SAMPLED_FOR_ERROR_REPLAY, true);
        }
        if (bean.getLoadTime() > 0) {
            fields.put(Constants.KEY_RUM_VIEW_LOAD, bean.getLoadTime());
        }
        fields.remove(Constants.KEY_RUM_VIEW_NETWORK_SETTLED_TIME);
        fields.remove(Constants.KEY_RUM_VIEW_INTERACTION_TO_NEXT_VIEW_TIME);
        if (bean.networkSettledTime != null) {
            fields.put(Constants.KEY_RUM_VIEW_NETWORK_SETTLED_TIME, bean.networkSettledTime);
        }
        if (bean.interactionToNextViewTime != null) {
            fields.put(Constants.KEY_RUM_VIEW_INTERACTION_TO_NEXT_VIEW_TIME, bean.interactionToNextViewTime);
        }
        fields.put(Constants.KEY_RUM_VIEW_ACTION_COUNT, bean.getActionCount());
        fields.put(Constants.KEY_RUM_VIEW_RESOURCE_COUNT, bean.getResourceCount());
        fields.put(Constants.KEY_RUM_VIEW_ERROR_COUNT, bean.getErrorCount());
        if (bean.isClose()) {
            fields.put(Constants.KEY_RUM_VIEW_TIME_SPENT, bean.getTimeSpent());
        } else {
            fields.put(Constants.KEY_RUM_VIEW_TIME_SPENT, System.nanoTime() - bean.getStartTimeNanoForDuration());
        }
        fields.put(Constants.KEY_RUM_VIEW_LONG_TASK_COUNT, bean.getLongTaskCount());
        attachViewLongTaskRate(bean, fields);
        fields.put(Constants.KEY_RUM_VIEW_IS_ACTIVE, !bean.isClose());
        fields.put(Constants.KEY_RUM_SDK_VIEW_UPDATE_TIME, bean.getViewUpdateTime());

        if (FTMonitorManager.get().isDeviceMetricsMonitorType(DeviceMetricsMonitorType.CPU)) {
            double cpuTickCountPerSecond = bean.getCpuTickCountPerSecond();
            long cpuTickCount = bean.getCpuTickCount();
            if (cpuTickCountPerSecond > -1) {
                fields.put(Constants.KEY_CPU_TICK_COUNT_PER_SECOND, cpuTickCountPerSecond);
            }
            if (cpuTickCount > -1) {
                fields.put(Constants.KEY_CPU_TICK_COUNT, cpuTickCount);
            }
        }
        if (FTMonitorManager.get().isDeviceMetricsMonitorType(DeviceMetricsMonitorType.MEMORY)) {
            fields.put(Constants.KEY_MEMORY_MAX, bean.getMemoryMax());
            fields.put(Constants.KEY_MEMORY_AVG, bean.getMemoryAvg());
        }
        if (FTMonitorManager.get().isDeviceMetricsMonitorType(DeviceMetricsMonitorType.BATTERY)) {
            fields.put(Constants.KEY_BATTERY_CURRENT_AVG, bean.getBatteryCurrentAvg());
            fields.put(Constants.KEY_BATTERY_CURRENT_MAX, bean.getBatteryCurrentMax());
        }
        if (FTMonitorManager.get().isDeviceMetricsMonitorType(DeviceMetricsMonitorType.FPS)) {
            fields.put(Constants.KEY_FPS_AVG, bean.getFpsAvg());
            fields.put(Constants.KEY_FPS_MINI, bean.getFpsMini());
        }
        if (bean.getLastErrorTime() > 0) {
            fields.put(Constants.KEY_RUM_SESSION_ERROR_TIMESTAMP, bean.getLastErrorTime());
        }
        FTTrackInner.getInstance().rum(bean.getStartTime(),
                Constants.FT_MEASUREMENT_RUM_VIEW, tags, fields, new RunnerCompleteCallBack() {
                    @Override
                    public void onComplete() {
                        FTDataStoreManager.get().updateViewUploadTime(bean.getId(), System.currentTimeMillis());
                    }
                }, bean.getCollectType());
    }

    void initParams(FTRUMConfig config) {
        timingReleased = true;
        timingEpoch = new Object();
        clearViewTiming();
        initialResourceIdentifier = config.getInitialResourceIdentifier();
        interactionToNextViewMetric = new InteractionToNextViewMetric(config.getLastInteractionIdentifier());
        timingReleased = false;
        sampleRate = config.getSamplingRate();
        rumAppId = config.getRumAppId();
        persistHistoricalAnrContext = config.isEnableTrackAppANR()
                && ANRStrategy.shouldUseHistoricalAnr(Build.VERSION.SDK_INT);
        sessionErrorSampleError = config.getSessionErrorSampleRate();
        issueFieldEnricher = new FTIssueFieldEnricher(config.getIssueDataProvider());
        synchronized (sessionRefreshLock) {
            sessionId = Utils.randomUUID();
            currentSession = new SessionSnapshot(sessionId, "sdk_init");
            lastSessionTime = System.nanoTime();
            lastUserActiveTime = lastSessionTime;
        }
        appStateHistory();
        syntheticViewMap.clear();
        checkSessionKeep(sessionId, sampleRate, sessionErrorSampleError);
    }

    void closePreviousProcessRumData() {
        EventConsumerThreadPool.get().execute(new Runnable() {
            @Override
            public void run() {
                FTDataStoreManager.get().closeAllActionAndView();
            }
        });
    }

    void updateWebviewContainerProperty(String viewId, Map<String, Object> map) {
        if (activeView != null) {
            if (viewId.equals(activeView.getId())) {
                activeView.getProperty().putAll(map);
                String attr = activeView.getAttrJsonString();
                EventConsumerThreadPool.get().execute(new Runnable() {
                    @Override
                    public void run() {
                        FTDataStoreManager.get().updateViewExtraAttr(viewId, attr);
                    }
                });
            }
        }
    }

    void updateSessionViewMap(Map<String, Object> map) {
        if (activeView != null) {
            if (map.containsKey(Constants.KEY_RUM_VIEW_ID)) {
                String viewId = HashMapUtils.getString(map, Constants.KEY_RUM_VIEW_ID);
                if (viewId.equals(activeView.getId())) {
                    if (map.containsKey(viewId)) {
                        Object viewMap = map.get(viewId);
                        if (viewMap instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> dataMap = (Map<String, Object>) viewMap;
                            if (dataMap.containsKey(SessionReplayBridge.VIEW_RECORDS_COUNT_KEY)) {
                                activeView.setRecordsCount(HashMapUtils.getLong(dataMap,
                                        SessionReplayBridge.VIEW_RECORDS_COUNT_KEY));
                            }
                            if (dataMap.containsKey(SessionReplayBridge.HAS_REPLAY_KEY)) {
                                boolean currentHasReplay = HashMapUtils.getBoolean(dataMap,
                                        SessionReplayBridge.HAS_REPLAY_KEY);
                                boolean preHasReplay = activeView.isHasReplay();
                                if (!preHasReplay && currentHasReplay) {
                                    String updateViewId = activeView.getId();
                                    boolean sampledError = HashMapUtils.getBoolean(dataMap,
                                            SessionReplayBridge.SAMPLED_ON_ERROR);
                                    activeView.setHasReplay(!sampledError);
                                    activeView.setSessionReplayErrorSampled(sampledError);
                                    String attr = activeView.getAttrJsonString();
                                    EventConsumerThreadPool.get().execute(new Runnable() {
                                        @Override
                                        public void run() {
                                            FTDataStoreManager.get().updateViewExtraAttr(updateViewId, attr);
                                        }
                                    });

                                }
                            }

                        }
                    }
                }
            }
        }
    }

    /**
     * According to the sampling rate, confirm whether this session_id needs to be collected
     *
     * @param sessionId
     * @param sampleRate
     */
    private void checkSessionKeep(String sessionId, float sampleRate, float errorSampleRate) {
        boolean sessionCollect = Utils.enableTraceSamplingRate(sampleRate);
        if (!sessionCollect) {
            addSessionToFilter(notCollectArr, sessionId, false);

            boolean sessionErrorCollect = Utils.enableTraceSamplingRate(errorSampleRate);
            if (!sessionErrorCollect) {
                addSessionToFilter(notSessionErrorCollectArr, sessionId, true);
            }
        }

    }

    private void addSessionToFilter(List<String> sessionList, String sessionId, boolean isErrorSession) {
        synchronized (isErrorSession ? notSessionErrorCollectArr : notCollectArr) {
            if (sessionList.size() >= SESSION_FILTER_CAPACITY) {
                try {
                    sessionList.remove(0);
                } catch (IndexOutOfBoundsException e) {
                    LogUtils.d(TAG, "Session list remove error: " + LogUtils.getStackTraceString(e));
                }
            }
            sessionList.add(sessionId);
        }
        LogUtils.w(TAG, String.format("According to FTRUMConfig %s sampling rate, not hit, Session Track-> session_id: %s",
                isErrorSession ? "errorSampleRate" : "SampleRate", sessionId));
    }

    /**
     * Confirm whether the session needs to be collected
     *
     * @param sessionId
     * @return
     */
    public CollectType checkSessionWillCollect(String sessionId) {
        if (!notCollectArr.contains(sessionId)) {
            return CollectType.COLLECT_BY_SAMPLE;
        } else if (!notSessionErrorCollectArr.contains(sessionId)) {
            return CollectType.COLLECT_BY_ERROR_SAMPLE;
        } else {
            return CollectType.NOT_COLLECT;
        }
    }

    public void release() {
        timingReleased = true;
        synchronized (timingViews) {
            for (ActiveViewBean view : timingViews.values()) view.networkSettledMetric.stop();
        }
        // Reset debounce timestamps
        synchronized (generateLock) {
            lastGenerateTime = 0;
        }

        mHandler.removeCallbacks(mActionRecheckRunner);
        activeAction = null;
        if (activeView != null) {
            // Force generate final data before release
            generateRumData(true);
            activeView = null;
        }
        notCollectArr.clear();
        notSessionErrorCollectArr.clear();
        resourceBeanMap.clear();
        closingActions.clear();
        preActivityDuration.clear();
        automaticViewOwner = null;
        automaticView = false;
        viewList.clear();
        syntheticViewMap.clear();
        issueFieldEnricher = new FTIssueFieldEnricher(null);
        Object releasedEpoch = timingEpoch;
        EventConsumerThreadPool.get().execute(() -> {
            if (timingEpoch == releasedEpoch) {
                clearViewTiming();
                initialResourceIdentifier = new FTTimeBasedInitialResourceIdentifier();
                interactionToNextViewMetric = new InteractionToNextViewMetric(null);
            }
        });
    }

    /**
     * Check the time to add AddResource data
     *
     * @param key
     * @param bean
     */
    void checkToAddResource(String key, ResourceBean bean) {
        //LogUtils.d(TAG, "checkToAddResource:" + key + ",header：" + bean.requestHeader + "," + bean.url);
        if (bean.contentSet && bean.netStateSet) {
            putRUMResourcePerformance(key);
        }
    }

}
