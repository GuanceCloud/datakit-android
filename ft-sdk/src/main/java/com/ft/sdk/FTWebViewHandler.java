package com.ft.sdk;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import com.ft.sdk.garble.bean.CollectType;
import com.ft.sdk.garble.bean.LogBean;
import com.ft.sdk.garble.utils.AopUtils;
import com.ft.sdk.garble.utils.Constants;
import com.ft.sdk.garble.utils.DCSWebViewUtils;
import com.ft.sdk.garble.utils.LogUtils;
import com.ft.sdk.garble.utils.TBSWebViewUtils;
import com.ft.sdk.garble.utils.Utils;
import com.ft.sdk.internal.RUMCustomKeys;

import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Used to receive application-level webview data indicators
 * Requires use of web js sdk
 * <a href="https://github.com/GuanceCloud/datakit-js">datakit-js</a>,
 * {@link #FT_WEB_VIEW_JAVASCRIPT_BRIDGE}，
 * See Demo in app/src/main/assets/local_sample.html
 *
 * @author Brandon
 */
final class FTWebViewHandler implements WebAppInterface.JsReceiver {

    private static final String LOG_TAG = Constants.LOG_TAG_PREFIX + "FTWebViewHandler";

    /**
     * Callback status, true is normal, false is abnormal
     */
    public static final String WEB_JS_STATUS = "status";

    /**
     * Used to mark the callback tag, the value is time ms
     */
    public static final String WEB_JS_INNER_TAG = "_tag";
    /**
     * RUM data
     */
    public static final String WEB_JS_TYPE_RUM = "rum";

    /**
     * webview session replay data
     */
    public static final String WEB_JS_TYPE_SESSION_REPLAY = "session_replay";
    /**
     * Indicator type transmission
     */
    public static final String WEB_JS_TYPE_TRACK = "track";
    /**
     * Log type data
     */
    public static final String WEB_JS_TYPE_LOG = "log";
    /**
     * url verification, used to verify that the address belongs to the whitelist
     */
    public static final String WEB_JS_TYPE_URL_VERIFY = "urlVerify";

    /**
     * Pass method name
     */
    public static final String WEB_JS_NAME = "name";
    /**
     * Method parameters
     */
    public static final String WEB_JS_DATA = "data";

    /**
     * Requires use of Web
     */
    private static final String FT_WEB_VIEW_JAVASCRIPT_BRIDGE = "FTWebViewJavascriptBridge";

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private String nativeViewName;
    private long slotID;
    private String webViewId;
    private String nativeViewId;

    private Object dataBatcher;
    private View mWebView;
    private boolean isDCWebView = false;

    private final ConcurrentHashMap<String, Map<String, Object>> webViewLinkMap = new ConcurrentHashMap<>();

    /**
     * Timer interval, 10 seconds
     */
    private static final long SNAPSHOT_INTERVAL_MS = 10000; // 10 seconds

    /**
     * Delay before stopping to accept Session Replay data when WebView becomes inactive, 2 seconds
     */
    private static final long SESSION_REPLAY_DATA_STOP_DELAY_MS = 2000; // 2 seconds

    /**
     * Timer Runnable for periodically calling JS method
     */
    private Runnable snapshotRunnable;

    /**
     * Whether the timer is running
     */
    private boolean isTimerRunning = false;

    /**
     * Timestamp when WebView became inactive, 0 means WebView is active
     */
    private volatile long inactiveTimestamp = 0;

    /**
     * Register js method in web view
     *
     * @param webview
     */
    public void setWebView(View webview) {
        FTRUMConfig rumConfig = FTRUMConfigManager.get().getConfig();
        FTLoggerConfig loggerConfig = FTLoggerConfigManager.get().getConfig();
        if (!shouldInstallWebViewBridge(rumConfig, loggerConfig)) {
            return;
        }

        FTSDKConfig baseConfig = FTSdk.checkInstallState()
                ? FTSdk.get().getBaseConfig() : null;
        String[] allowWebViewHost = resolveAllowedWebViewHosts(baseConfig, rumConfig);
        if (isRumWebViewEnabled(rumConfig) && FTSdk.isSessionReplaySupport()) {
            setWebView(webview, allowWebViewHost,
                    SessionReplayBridge.getPrivacyLevel(), new String[]{"records"});
        } else {
            setWebView(webview, allowWebViewHost);
        }
    }

    static boolean shouldInstallWebViewBridge(FTRUMConfig rumConfig,
                                              FTLoggerConfig loggerConfig) {
        return isRumWebViewEnabled(rumConfig)
                || loggerConfig != null && loggerConfig.isEnableWebViewLog();
    }

    static boolean isRumWebViewEnabled(FTRUMConfig rumConfig) {
        return rumConfig != null
                && rumConfig.isRumEnable()
                && rumConfig.isEnableTraceWebView();
    }

    static String[] resolveAllowedWebViewHosts(FTSDKConfig baseConfig,
                                               FTRUMConfig rumConfig) {
        if (baseConfig != null) {
            if (baseConfig.getRemoteAllowWebViewHost() != null) {
                return baseConfig.getRemoteAllowWebViewHost();
            }
            if (baseConfig.isAllowWebViewHostConfigured()) {
                return baseConfig.getAllowWebViewHost();
            }
        }
        return rumConfig == null ? null : rumConfig.getAllowWebViewHost();
    }

    private void setWebView(View webview, String[] allowWebViewHost) {
        setWebView(webview, allowWebViewHost, null, null);
    }

    private void setWebView(View webview, String[] allowWebViewHost,
                            String privacyLevel, String[] capabilities) {
        mWebView = webview;
        Activity activity = AopUtils.getActivityFromContext(webview.getContext());
        nativeViewName = AopUtils.getClassName(activity);
        getRelativeNativeViewId();//  while be error,when WebView -> NativeView -> WebView
        if (webview instanceof WebView) {
            ((WebView) webview).getSettings().setJavaScriptEnabled(true);
            ((WebView) webview).addJavascriptInterface(new WebAppInterface(webview.getContext(), this,
                            allowWebViewHost, privacyLevel, capabilities),
                    FT_WEB_VIEW_JAVASCRIPT_BRIDGE);
            isDCWebView = DCSWebViewUtils.isDCWebViewInstance(webview);
        }
        // Handle TBS WebView using optimized utility
        else if (TBSWebViewUtils.isTBSWebViewInstance(webview)) {
            TBSWebViewUtils.setJavaScriptEnabled(webview, true);
            TBSWebViewUtils.addJavascriptInterface(webview, new WebAppInterface(webview.getContext(), this,
                            allowWebViewHost, privacyLevel, capabilities),
                    FT_WEB_VIEW_JAVASCRIPT_BRIDGE);
        }
        webview.setTag(R.id.ft_webview_handled_tag_view_value, "handled");
        if (capabilities != null && capabilities.length > 0) {
            slotID = System.identityHashCode(webview);
            dataBatcher = SessionReplayBridge.newWebViewDataBatcher(isDCWebView);
            // Initialize inactive timestamp to 0 (active state)
            inactiveTimestamp = 0;
            checkAndStartSnapshotTimer();
        }
    }

    private void getRelativeNativeViewId() {
        String viewId = FTRUMInnerManager.get().getViewId();

        // Get bound viewId from SlotIdWebviewBinder by slotId
        if (slotID != 0) {
            String boundViewId = SessionReplayBridge.getSlotViewId(slotID);
            if (boundViewId != null) {
                viewId = boundViewId;
            }
        }

        if (nativeViewId == null) {
            nativeViewId = viewId;
        }
    }

    static String resolveContainerViewId(String nativeViewId, String boundViewId) {
        if (!Utils.isNullOrEmpty(boundViewId)
                && !boundViewId.equals(SessionReplayBridge.NULL_UUID)) {
            return boundViewId;
        }
        return nativeViewId;
    }

    /**
     * Register callback for viewId changes
     * Bind callback to slotId with the given globalContextViewId
     */
    private void registerViewChangeCallback(long slotId, String globalContextViewId) {
        SessionReplayBridge.bindSlot(slotId, globalContextViewId,
                new WeakViewChangeCallback(this));

        // Register slot rebind callback to restore timer when same slotId is rebound
        SessionReplayBridge.setSlotRebindCallback(slotId,
                new WeakSlotRebindCallback(this));
    }

    private static final class WeakViewChangeCallback
            implements SessionReplayBridge.ViewChangeCallback {
        private final WeakReference<FTWebViewHandler> handlerReference;

        private WeakViewChangeCallback(FTWebViewHandler handler) {
            handlerReference = new WeakReference<>(handler);
        }

        @Override
        public void onViewChanged(String viewId) {
            FTWebViewHandler handler = handlerReference.get();
            if (handler != null) {
                handler.rebindView(viewId);
            }
        }
    }

    private static final class WeakSlotRebindCallback
            implements SessionReplayBridge.SlotRebindCallback {
        private final WeakReference<FTWebViewHandler> handlerReference;

        private WeakSlotRebindCallback(FTWebViewHandler handler) {
            handlerReference = new WeakReference<>(handler);
        }

        @Override
        public void onSlotRebound(long slotId) {
            FTWebViewHandler handler = handlerReference.get();
            if (handler != null && handler.slotID == slotId) {
                handler.checkAndStartSnapshotTimer();
                LogUtils.d(LOG_TAG, "Slot rebind detected, restored snapshot timer and resumed accepting Session Replay data for slotId:" + slotId);
            }
        }
    }

    /**
     * Rebind view when viewId changes
     * This method implements the rebind logic similar to line 282 in sendEvent
     *
     * @param globalContextViewId The viewId to rebind
     */
    private void rebindView(String globalContextViewId) {
        if (!FTSdk.isSessionReplaySupport()) {
            return;
        }

        // Get rumLinkData from webViewLinkMap if available
        Map<String, Object> rumLinkData = null;
        if (webViewId != null) {
            rumLinkData = webViewLinkMap.get(webViewId);
        }

        if (rumLinkData == null || rumLinkData.isEmpty()) {
            return;
        }

        // First bind - same logic as line 282
        if (!Utils.isNullOrEmpty(globalContextViewId)
                && !globalContextViewId.equals(SessionReplayBridge.NULL_UUID)) {

            if (SessionReplayBridge.checkFieldContextChanged(globalContextViewId, rumLinkData)) {
                //update rum globalContext
                FTRUMInnerManager.get().updateWebviewContainerProperty(globalContextViewId, rumLinkData);
                //link globalContext with Native Container View
                SessionReplayBridge.appendRumLinkKeysWithView(globalContextViewId, rumLinkData);
                SessionReplayBridge.tryGetFullSnapshotForLinkView();
                LogUtils.d(LOG_TAG, "Rebind View - Track SlotID tryGetFullSnapshot:" + globalContextViewId + ",slotId:" + slotID);
            }
        }
    }


    public FTWebViewHandler() {
    }


    @Override
    public void sendEvent(String s) {
        sendEvent(s, null);
    }

    /**
     * datakit-js in webview called channel method, processing datakit business logic related
     * {@link #WEB_JS_NAME}
     * {@link #WEB_JS_TYPE_RUM}
     * {@link #WEB_JS_TYPE_TRACK}  (not involved)
     * {@link #WEB_JS_TYPE_LOG}
     * {@link #WEB_JS_TYPE_URL_VERIFY} (not involved)
     *
     * @param s
     * @param callbackMethod
     */
    @Override
    public void sendEvent(String s, String callbackMethod) {
        try {
            LogUtils.d(LOG_TAG, "sendEvent：" + s);
            JSONObject json = new JSONObject(s);
            String name = json.optString(WEB_JS_NAME);
            JSONObject data = json.optJSONObject(WEB_JS_DATA);
            String tag = json.optString(WEB_JS_INNER_TAG);
            if (name.equals(WEB_JS_TYPE_RUM)) {
                if (!isRumWebViewEnabled(FTRUMConfigManager.get().getConfig())) return;
                if (data != null) {
                    JSONObject jsonTags = data.optJSONObject(Constants.TAGS);
                    JSONObject jsonFields = data.optJSONObject(Constants.FIELDS);
                    if (jsonTags == null) {
                        jsonTags = new JSONObject();
                    }
                    if (jsonFields == null) {
                        jsonFields = new JSONObject();
                    }

                    String sessionId = FTRUMInnerManager.get().getSessionId();
                    webViewId = jsonTags.optString("view_id");
                    jsonTags.put(Constants.KEY_RUM_SESSION_ID, sessionId);
                    jsonTags.put(Constants.KEY_RUM_VIEW_IS_WEB_VIEW, true);

                    String measurement = data.optString(Constants.MEASUREMENT);
                    if (Constants.FT_MEASUREMENT_RUM_VIEW.equals(measurement)) {
                        jsonFields.put(Constants.KEY_RUM_VIEW_IS_ACTIVE, false);
                    }
                    String referrer = jsonTags.optString(Constants.KEY_RUM_VIEW_REFERRER);
                    if (Utils.isNullOrEmpty(referrer)) {
                        jsonTags.put(Constants.KEY_RUM_VIEW_REFERRER, nativeViewName);
                    }

                    HashMap<String, Object> dynamicTags = FTRUMConfigManager.get().getRUMPublicDynamicTags();
                    HashMap<String, Object> tagMaps = RUMCustomKeys.copy(Utils.jsonToMap(jsonTags));
                    RUMCustomKeys.putUserProperties(tagMaps, dynamicTags);
                    HashMap<String, Object> fieldMaps = Utils.jsonToMap(jsonFields);

                    long time = data.optLong(Constants.TIME) * 1000000;
                    if (measurement.equals(Constants.FT_MEASUREMENT_RUM_ERROR)) {
                        SyncTaskManager.get().setErrorTimeLine(time, null);
                    }
                    getRelativeNativeViewId();

                    // Get viewId by slotId
                    String globalContextViewId = null;
                    if (slotID != 0) {
                        globalContextViewId = SessionReplayBridge.getSlotViewId(slotID);
                    }
                    String containerViewId = resolveContainerViewId(
                            nativeViewId, globalContextViewId);

                    if (FTSdk.isSessionReplaySupport()) {
                        if (!Utils.isNullOrEmpty(containerViewId)
                                && !containerViewId.equals(SessionReplayBridge.NULL_UUID)) {
                            HashMap<String, String> source = new HashMap<>();
                            source.put("source", "android");
                            source.put("view_id", containerViewId);
                            tagMaps.put("container", Utils.hashMapObjectToJson(source));

                        }

                        // Check if keys in tagMaps and fieldMaps contain characters from RumLinkKeys
                        String[] rumLinkKeys = SessionReplayBridge.getRumLinkKeys();
                        if (rumLinkKeys != null && rumLinkKeys.length > 0) {
                            String webViewId = (String) tagMaps.get("view_id");
                            if (!Utils.isNullOrEmpty(webViewId)) {
                                ConcurrentHashMap<String, Object> rumLinkData = new ConcurrentHashMap<>();

                                // Check keys in tagMaps
                                for (String rumKey : rumLinkKeys) {
                                    for (String tagKey : tagMaps.keySet()) {
                                        if (tagKey.equals(rumKey) && tagMaps.get(tagKey) != null) {
                                            rumLinkData.put(tagKey, tagMaps.get(tagKey));
                                        }
                                    }
                                }

                                // Check keys in fieldMaps
                                for (String rumKey : rumLinkKeys) {
                                    for (String fieldKey : fieldMaps.keySet()) {
                                        if (fieldKey.equals(rumKey) && fieldMaps.get(fieldKey) != null) {
                                            rumLinkData.put(fieldKey, fieldMaps.get(fieldKey));
                                        }
                                    }
                                }

                                // Store matched data to global hashMap if any matches found
                                if (!rumLinkData.isEmpty()) {
                                    //link globalContext with Webview
                                    if (Utils.checkContextChanged(webViewId, webViewLinkMap, rumLinkData)) {
                                        webViewLinkMap.put(webViewId, rumLinkData);
                                    }

                                    //First bind
                                    if (!Utils.isNullOrEmpty(globalContextViewId)
                                            && !globalContextViewId.equals(SessionReplayBridge.NULL_UUID)) {

                                        if (SessionReplayBridge.checkFieldContextChanged(globalContextViewId, rumLinkData)) {
                                            //update rum globalContext
                                            FTRUMInnerManager.get().updateWebviewContainerProperty(globalContextViewId, rumLinkData);
                                            //link globalContext with Native Container View
                                            SessionReplayBridge.appendRumLinkKeysWithView(globalContextViewId, rumLinkData);
                                            SessionReplayBridge.tryGetFullSnapshotForLinkView();
                                            LogUtils.d(LOG_TAG, "Track SlotID tryGetFullSnapshot:" + globalContextViewId + ",slotId:" + slotID);

                                            registerViewChangeCallback(slotID, globalContextViewId);

                                        }
                                    }
                                }
                            }
                        }
                    }

                    CollectType collectType = FTRUMInnerManager.get().checkSessionWillCollect(sessionId);
                    FTTrackInner.getInstance().rumWebView(time, measurement,
                            tagMaps, fieldMaps, collectType);
                }

            } else if (name.equals(WEB_JS_TYPE_SESSION_REPLAY)) {
                if (!isRumWebViewEnabled(FTRUMConfigManager.get().getConfig())
                        || !FTSdk.isSessionReplaySupport()) return;
                
                // Check if WebView is active
                boolean isActive = isWebViewActive();
                
                long currentTime = System.currentTimeMillis();
                
                if (!isActive) {
                    // If WebView is not active, record the timestamp when it became inactive
                    if (inactiveTimestamp == 0) {
                        inactiveTimestamp = currentTime;
                        LogUtils.d(LOG_TAG, "WebView became inactive, recording timestamp, slotID:" + slotID);
                    }
                    
                    // Check if inactive time exceeds the delay threshold
                    if (currentTime - inactiveTimestamp >= SESSION_REPLAY_DATA_STOP_DELAY_MS) {
                        LogUtils.d(LOG_TAG, "WebView inactive for 2+ seconds, skipping Session Replay data, slotID:" + slotID);
                        return;
                    }
                } else {
                    // If WebView becomes active again, clear the inactive timestamp
                    if (inactiveTimestamp != 0) {
                        inactiveTimestamp = 0;
                        LogUtils.d(LOG_TAG, "WebView active again, resumed accepting Session Replay data, slotID:" + slotID);
                    }
                }
                
                if (data != null) {
                    if (FTRUMInnerManager.get().checkSessionWillCollect(
                            FTRUMInnerManager.get().getSessionId()) != CollectType.NOT_COLLECT) {
                        data.put("slotId", slotID + "");

                        SessionReplayBridge.onWebViewData(dataBatcher,
                                FTRUMInnerManager.get().getApplicationID(),
                                FTRUMInnerManager.get().getSessionId(),
                                webViewId,
                                webViewLinkMap.get(webViewId),
                                data.toString());
                    }
                }
            } else if (name.equals(WEB_JS_TYPE_TRACK)) {
                //no use
            } else if (name.equals(WEB_JS_TYPE_LOG)) {
                FTLoggerConfig loggerConfig = FTLoggerConfigManager.get().getConfig();
                if (loggerConfig != null && loggerConfig.isEnableWebViewLog()) {
                    if (data == null) {
                        LogUtils.d(LOG_TAG, "Ignore WebView log event without object data");
                    } else {
                        LogBean logBean = WebViewLogEventMapper.map(data);
                        if (logBean != null) {
                            TrackLogManager.get().trackLog(logBean, false);
                        } else {
                            LogUtils.d(LOG_TAG, "Ignore invalid WebView log event");
                        }
                    }
                }
            } else if (name.equals(WEB_JS_TYPE_URL_VERIFY)) {
                //no use
            }
            if (callbackMethod != null && !callbackMethod.isEmpty()) {
                JSONObject retJson = new JSONObject();
                retJson.put(WEB_JS_STATUS, true);
                String ret = retJson.toString();
                String err = "{}";
                callbackFromNative(tag, callbackMethod, ret, err);
            }

        } catch (
                Exception e) {
            LogUtils.e(LOG_TAG, e.getMessage());
        }


    }

    /**
     * Add listener method
     *
     * @param s
     * @param callBackMethod
     */

    @Override
    public void addEventListener(String s, String callBackMethod) {

        try {
            JSONObject json = new JSONObject(s);
            String name = json.optString(WEB_JS_NAME);
            String tag = json.optString(WEB_JS_INNER_TAG);

            // NO implement
            String ret = "{}";
            String err = "{}";
            callbackFromNative(tag, callBackMethod, ret, err);
        } catch (JSONException e) {
            LogUtils.e(LOG_TAG, e.getMessage());
        }

    }

    /**
     * Call webview page js method
     *
     * @param method
     */
    private void callJsMethod(String method) {
        callJsMethod(method, null);
    }

    /**
     * Call webview page js method
     *
     * @param requestTag
     * @param callBackMethod callback method
     * @param retJsonString  Call successfully, return json data
     * @param errJsonString  Call is failed, return json data
     */
    private void callbackFromNative(String requestTag, String callBackMethod, String retJsonString, String errJsonString) {
        String separate = !retJsonString.isEmpty() && !errJsonString.isEmpty() ? "," : "";
        String jsStr = callBackMethod + "[\"" + requestTag + "\"](" + retJsonString + separate + errJsonString + ")";
        callJsMethod(jsStr);

    }

    /**
     * Call webview page js method, and accept page callback
     * Note: This method is called from sendEvent but we don't have direct access to the WebView
     * The actual JavaScript execution should be handled by the calling context
     *
     * @param method   js method
     * @param callback callback
     */
    private void callJsMethod(final String method, final CallbackFromJS callback) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mWebView instanceof WebView) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                        ((WebView) mWebView).evaluateJavascript(method, new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                if (callback != null) {
                                    callback.callBack(value);
                                }
                            }
                        });
                    } else {
                        LogUtils.e(LOG_TAG, "This Android Device may be low than 4.4, can't get js call Back ");
                        ((WebView) mWebView).loadUrl("javascript:" + method);
                    }
                } else if (TBSWebViewUtils.isTBSWebViewInstance(mWebView)) {
                    TBSWebViewUtils.evaluateJavascript(mWebView, method, new ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if (callback != null) {
                                callback.callBack(value);
                            }
                        }
                    });
                } else {
                    LogUtils.w(LOG_TAG, "Unsupported WebView type for JavaScript execution");
                }

            }
        });
    }


    /**
     * Page js callback
     */
    interface CallbackFromJS {
        void callBack(String content);
    }

    /**
     * Check if the WebView corresponding to current slotId is active
     *
     * @return true if WebView is active, false otherwise
     */
    private boolean isWebViewActive() {
        if (!FTActivityLifecycleCallbacks.isAppInForeground()) {
            return false;
        }

        if (!FTSdk.isSessionReplaySupport()) {
            return false;
        }

        // Check activation status from ViewBindingInfo
        if (slotID != 0) {
            boolean isActive = SessionReplayBridge.isSlotActive(slotID);
            if (!isActive) {
                return false;
            }
        }

        // Get current active viewId
        String activeViewId = FTRUMInnerManager.get().getViewId();
        if (activeViewId == null) {
            return false;
        }

        // Get the latest slotId globally
        long latestSlotId = SessionReplayBridge.getLatestSlotId();
        if (latestSlotId == 0) {
            return false;
        }

        // Check if current slotId is the latest slotId
        return slotID == latestSlotId;
    }

    /**
     * Start timer to call DATAFLUX_RUM.takeSubsequentFullSnapshot() every 10 seconds
     * Only calls JS method when WebView is active
     */
    private void checkAndStartSnapshotTimer() {
        // Start timer to call JS method every 10 seconds
        if (!SessionReplayBridge.isSampledOnErrorSession()) {
            return;
        }

        // Stop timer if it's already running
        stopSnapshotTimer();

        snapshotRunnable = new Runnable() {
            @Override
            public void run() {
                if (mWebView != null && isTimerRunning) {
                    // Only call JS method if WebView is active
                    if (isWebViewActive()) {
                        // Call JS method DATAFLUX_RUM.takeSubsequentFullSnapshot()
                        callJsMethod("DATAFLUX_RUM.takeSubsequentFullSnapshot()");
                        LogUtils.d(LOG_TAG, "slotId:" + slotID + ",invoke webview get FullSnapshot");

                        // Schedule next execution
                        if (isTimerRunning) {
                            mHandler.postDelayed(this, SNAPSHOT_INTERVAL_MS);
                        }
                    } else {
                        // Stop timer if WebView is not active
                        LogUtils.d(LOG_TAG, "WebView is not active, slotID:" + slotID + ", stopping snapshot timer");
                        stopSnapshotTimer();
                    }
                }
            }
        };

        isTimerRunning = true;
        // First execution after 10 seconds delay, then every 10 seconds
        mHandler.postDelayed(snapshotRunnable, SNAPSHOT_INTERVAL_MS);
        LogUtils.d(LOG_TAG, "Started snapshot timer, will call DATAFLUX_RUM.takeSubsequentFullSnapshot() every 10 seconds when WebView is active");
    }

    /**
     * Stop the timer
     */
    private void stopSnapshotTimer() {
        isTimerRunning = false;
        if (snapshotRunnable != null) {
            mHandler.removeCallbacks(snapshotRunnable);
            snapshotRunnable = null;
            LogUtils.d(LOG_TAG, "Stopped snapshot timer");
        }
    }


}
