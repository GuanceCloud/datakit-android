package com.ft.sdk;

import android.app.ActivityManager;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Package-private lifecycle notifications. Dynamic receivers never start another process. */
final class ProcessVisibilityChannel {
    private final Application application;
    private final Runnable changed;
    private final String action;
    private final String permission;
    private final String instance = UUID.randomUUID().toString();
    private final Map<Integer, Peer> peers = new HashMap<>();
    private long sequence;
    private boolean visible;
    private boolean known;
    private boolean registered;

    ProcessVisibilityChannel(Application application, Handler handler, Runnable changed) {
        this.application = application;
        this.changed = changed;
        action = application.getPackageName() + ".ft.sdk.UI_STATE";
        permission = application.getPackageName() + ".ft.sdk.permission.UI_STATE";
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                application.registerReceiver(receiver, new IntentFilter(action), permission, handler,
                        Context.RECEIVER_NOT_EXPORTED);
            } else {
                application.registerReceiver(receiver, new IntentFilter(action), permission, handler);
            }
            registered = true;
            send(true);
        } catch (RuntimeException ignored) {
            // Optional notification channel; lifecycle collection remains available locally.
        }
    }

    void publish(boolean visible) {
        if (known && this.visible == visible) return;
        known = true;
        this.visible = visible;
        send(false);
    }

    private void send(boolean request) {
        if (!registered) return;
        Intent intent = new Intent(action).setPackage(application.getPackageName())
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra("pid", Process.myPid()).putExtra("instance", instance)
                .putExtra("sequence", ++sequence).putExtra("visible", visible)
                .putExtra("elapsed", SystemClock.elapsedRealtimeNanos())
                .putExtra("known", known).putExtra("request", request);
        try {
            application.sendBroadcast(intent, permission);
        } catch (RuntimeException ignored) { }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!registered || intent == null || !action.equals(intent.getAction())) return;
            int pid = intent.getIntExtra("pid", -1);
            if (pid <= 0 || pid == Process.myPid() || !isOwnProcess(pid)) return;
            String token = intent.getStringExtra("instance");
            long seq = intent.getLongExtra("sequence", -1);
            long elapsed = intent.getLongExtra("elapsed", -1);
            if (token == null || seq < 1 || elapsed < 0
                    || elapsed > SystemClock.elapsedRealtimeNanos()) return;
            if (!intent.getBooleanExtra("known", false)) {
                if (intent.getBooleanExtra("request", false)) send(false);
                return;
            }
            Peer previous = peers.get(pid);
            if (previous != null && (elapsed < previous.elapsed
                    || (token.equals(previous.instance) && seq <= previous.sequence))) return;
            peers.put(pid, new Peer(token, seq, elapsed, intent.getBooleanExtra("visible", false)));
            com.ft.sdk.garble.utils.LogUtils.d(com.ft.sdk.garble.utils.Constants.LOG_TAG_PREFIX
                    + "AppStateMonitor", "peer:" + pid + ",visible:" + intent.getBooleanExtra("visible", false));
            changed.run();
            if (intent.getBooleanExtra("request", false)) send(false);
        }
    };

    private boolean isOwnProcess(int pid) {
        try {
            ActivityManager manager = (ActivityManager) application.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> processes = manager == null
                    ? null : manager.getRunningAppProcesses();
            if (processes == null) return false;
            java.util.Set<Integer> live = new java.util.HashSet<>();
            boolean found = false;
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process.uid != Process.myUid()) continue;
                live.add(process.pid);
                if (process.pid == pid && process.pkgList != null) {
                    for (String pkg : process.pkgList) {
                        if (application.getPackageName().equals(pkg)) found = true;
                    }
                }
            }
            peers.keySet().retainAll(live);
            return found;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    Boolean visible(int pid) {
        Peer peer = peers.get(pid);
        return peer == null ? null : peer.visible;
    }

    void close() {
        if (registered) {
            try {
                application.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {
                // The host may already have released its registered receivers.
            } finally {
                registered = false;
            }
        }
        peers.clear();
    }

    private static final class Peer {
        final String instance;
        final long sequence;
        final long elapsed;
        final boolean visible;
        Peer(String instance, long sequence, long elapsed, boolean visible) {
            this.instance = instance;
            this.sequence = sequence;
            this.elapsed = elapsed;
            this.visible = visible;
        }
    }
}
