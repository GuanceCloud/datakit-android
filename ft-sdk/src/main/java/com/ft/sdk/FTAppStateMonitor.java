package com.ft.sdk;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import com.ft.sdk.garble.utils.Constants;
import com.ft.sdk.garble.utils.LogUtils;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Shared, process-lifetime visibility source for launch, RUM history and collection policy. */
final class FTAppStateMonitor implements ComponentCallbacks2 {
    private static final long CHECK_DELAY_MS = 250;
    private static final class Holder {
        static final FTAppStateMonitor INSTANCE = new FTAppStateMonitor();
    }
    static FTAppStateMonitor get() { return Holder.INSTANCE; }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<Activity> started = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<Activity> resumed = Collections.newSetFromMap(new WeakHashMap<>());
    private Application application;
    private ProcessVisibilityChannel channel;
    private boolean observedActivity;
    private boolean localUiStopped;
    private long checkDelay = CHECK_DELAY_MS;
    private final Runnable check = this::checkBackground;
    private volatile String visibility = AppStateHistory.UNKNOWN;
    private Runnable backgroundListener;
    private FTAppStartCounter launchCounter;
    void setLaunchCounter(FTAppStartCounter counter) { launchCounter = counter; }

    void setBackgroundListener(Runnable listener) { backgroundListener = listener; }
    boolean isForeground() { return AppStateHistory.FOREGROUND.equals(visibility); }
    int startedCount() { return started.size(); }
    void onBackgroundOrigin() { background(); }

    private void foreground() {
        if (AppStateHistory.FOREGROUND.equals(visibility)) return;
        FTActivityManager.get().appForeground();
        visibility = AppStateHistory.FOREGROUND;
        LogUtils.d(Constants.LOG_TAG_PREFIX + "AppStateMonitor", "state:foreground");
        launchCounter.onAppForeground();
        com.ft.sdk.garble.utils.FpsUtils.onAppForeground();
    }

    private void background() {
        if (AppStateHistory.BACKGROUND.equals(visibility)) return;
        long boundary = FTActivityManager.get().appBackGround();
        visibility = AppStateHistory.BACKGROUND;
        LogUtils.d(Constants.LOG_TAG_PREFIX + "AppStateMonitor", "state:background,boundary:" + boundary);
        launchCounter.onAppBackground();
        if (backgroundListener != null) backgroundListener.run();
        if (FTRUMConfigManager.get().isRumEnable()) {
            FTRUMInnerManager.get().onAppBackground(boundary);
        }
        com.ft.sdk.garble.utils.FpsUtils.onAppBackground();
    }

    private FTAppStateMonitor() { }

    void onApplicationCreated(Application app) {
        if (application == null && app != null) {
            application = app;
            application.registerComponentCallbacks(this);
            channel = new ProcessVisibilityChannel(application, handler, this::checkBackground);
        }
    }

    void onApplicationReady() {
        if (!observedActivity && launchCounter.isWaitingForFirstActivity()) {
            checkBackground();
        }
    }

    void onFirstActivityObserved() {
        if (!launchCounter.isLaunchStatePending()) return;
        observedActivity = true;
        handler.removeCallbacks(check);
        checkDelay = CHECK_DELAY_MS;
    }

    private boolean observe(Activity activity) {
        onApplicationCreated(activity.getApplication());
        observedActivity = true;
        return true;
    }

    void onCreated(Activity activity) {
        if (!observe(activity)) return;
        // A router may already have queued its replacement. Do not treat creation as an exit.
        localUiStopped = false;
    }

    void onStarted(Activity activity) {
        if (!observe(activity)) return;
        started.add(activity);
        localUiStopped = false;
        if (channel != null) channel.publish(true);
        foreground();
    }

    void onResumed(Activity activity) {
        if (!observe(activity)) return;
        started.add(activity);
        resumed.add(activity);
        localUiStopped = false;
        if (channel != null) channel.publish(true);
        foreground();
        handler.removeCallbacks(check);
        checkDelay = CHECK_DELAY_MS;
    }

    void onPaused(Activity activity) {
        if (!observe(activity)) return;
        resumed.remove(activity);
        scheduleCheck();
    }

    void onStopped(Activity activity) {
        if (!observe(activity)) return;
        started.remove(activity);
        resumed.remove(activity);
        if (started.isEmpty() && !activity.isChangingConfigurations()) {
            localUiStopped = true;
            if (channel != null) channel.publish(false);
            checkBackground();
        } else {
            scheduleCheck();
        }
    }

    void onDestroyed(Activity activity) {
        if (!observe(activity)) return;
        started.remove(activity);
        resumed.remove(activity);
        // onCreate -> finish -> onDestroy has no Stop. Confirm the process state after
        // the router's queued navigation, rather than inventing a background on Destroy.
        scheduleCheck();
    }

    private void scheduleCheck() {
        handler.removeCallbacks(check);
        if (application != null && resumed.isEmpty()
                && !AppStateHistory.BACKGROUND.equals(visibility)) {
            handler.postDelayed(check, checkDelay);
        }
    }

    private void checkBackground() {
        handler.removeCallbacks(check);
        if (!resumed.isEmpty() || application == null) return;
        try {
            ActivityManager.RunningAppProcessInfo current = new ActivityManager.RunningAppProcessInfo();
            if (!localUiStopped) ActivityManager.getMyMemoryState(current);
            if (!observedActivity) {
                if (!launchCounter.isWaitingForFirstActivity()) return;
                // Receivers/providers can start with foreground importance. Require an actual
                // background process snapshot before treating a later UI launch as background-origin.
                if (current.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                    launchCounter.onBackgroundBeforeFirstActivity(current.importance);
                    background();
                    return;
                }
            }
            // A paused Activity can still be visible (dialogs, split screen). Pause alone
            // is insufficient; a missing Stop requires evidence that our UI is hidden.
            boolean localHidden = localUiStopped
                    || current.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
            boolean siblingVisible = hasVisibleSibling();
            if (siblingVisible) foreground();
            if (observedActivity && localHidden && !siblingVisible) {
                LogUtils.d(Constants.LOG_TAG_PREFIX + "AppStartCounter",
                        "launch background observed,localUiStopped:" + localUiStopped
                                + ",importance:" + current.importance);
                background();
                return;
            }
        } catch (RuntimeException ignored) {
            // An unavailable process snapshot is not evidence of a background interval.
        }
        checkDelay = Math.min(1000, checkDelay * 2);
        scheduleCheck();
    }

    private boolean hasVisibleSibling() {
        ActivityManager manager = (ActivityManager) application.getSystemService(Context.ACTIVITY_SERVICE);
        // Preserve an explicit Stop/UI-hidden boundary if process enumeration is unavailable.
        // The process-importance fallback alone requires a complete sibling snapshot.
        if (manager == null) return !localUiStopped;
        List<ActivityManager.RunningAppProcessInfo> processes;
        try {
            processes = manager.getRunningAppProcesses();
        } catch (SecurityException ignored) {
            return !localUiStopped;
        }
        if (processes == null) return !localUiStopped;
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (process != null && process.uid == Process.myUid() && process.pid != Process.myPid()) {
                Boolean reported = channel == null ? null : channel.visible(process.pid);
                if (reported != null) {
                    if (reported) return true;
                    continue;
                }
            }
            if (process != null && process.uid == Process.myUid() && process.pid != Process.myPid()
                    && (process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                    || process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE)) {
                return true;
            }
        }
        return false;
    }

    @Override public void onTrimMemory(int level) {
        if (level == TRIM_MEMORY_UI_HIDDEN && observedActivity && resumed.isEmpty()) {
            localUiStopped = true;
            if (channel != null) channel.publish(false);
            checkBackground();
        }
    }

    @Override public void onLowMemory() { }
    @Override public void onConfigurationChanged(Configuration configuration) { }

    void stop() {
        if (channel != null) {
            channel.close();
            channel = null;
        }
        handler.removeCallbacks(check);
        started.clear();
        resumed.clear();
        observedActivity = false;
        visibility = AppStateHistory.UNKNOWN;
        localUiStopped = false;
        checkDelay = CHECK_DELAY_MS;
        if (application != null) {
            application.unregisterComponentCallbacks(this);
            application = null;
        }
    }
}
