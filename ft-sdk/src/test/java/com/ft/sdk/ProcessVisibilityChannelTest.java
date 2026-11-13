package com.ft.sdk;

import android.app.ActivityManager;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.powermock.reflect.Whitebox;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {23, 31})
@LooperMode(LooperMode.Mode.PAUSED)
public class ProcessVisibilityChannelTest {
    private Application app;
    private ProcessVisibilityChannel channel;
    private BroadcastReceiver receiver;
    private final AtomicInteger changes = new AtomicInteger();
    private int peerPid;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        peerPid = Process.myPid() + 100;
        ActivityManager.RunningAppProcessInfo peer = new ActivityManager.RunningAppProcessInfo();
        peer.pid = peerPid; peer.uid = Process.myUid();
        peer.pkgList = new String[]{app.getPackageName()};
        Shadows.shadowOf((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE))
                .setProcesses(Collections.singletonList(peer));
        channel = new ProcessVisibilityChannel(app, new Handler(Looper.getMainLooper()), changes::incrementAndGet);
        receiver = Whitebox.getInternalState(channel, "receiver");
    }

    @After public void cleanup() { channel.close(); }

    @Test public void peerStopIsDeliveredWithoutLocalActivityCallbackAndStaleMessagesAreIgnored() {
        receiver.onReceive(app, event(2, true));
        assertEquals(Boolean.TRUE, channel.visible(peerPid));
        receiver.onReceive(app, event(1, false));
        assertEquals(Boolean.TRUE, channel.visible(peerPid));
        assertEquals(1, changes.get());
        receiver.onReceive(app, event(3, false));
        assertEquals(Boolean.FALSE, channel.visible(peerPid));
        assertEquals(2, changes.get());
        channel.close();
        receiver.onReceive(app, event(4, true));
        assertEquals(2, changes.get());
    }

    @Test public void initialUnknownSnapshotDoesNotInventBackgroundAndFutureTimestampsAreRejected() {
        receiver.onReceive(app, event(1, false).putExtra("known", false));
        assertNull(channel.visible(peerPid));
        receiver.onReceive(app, event(2, true).putExtra("elapsed", Long.MAX_VALUE));
        assertNull(channel.visible(peerPid));
        assertEquals(0, changes.get());
    }

    private Intent event(long sequence, boolean visible) {
        return new Intent(app.getPackageName() + ".ft.sdk.UI_STATE")
                .putExtra("pid", peerPid).putExtra("instance", "peer-instance")
                .putExtra("sequence", sequence).putExtra("elapsed", SystemClock.elapsedRealtimeNanos())
                .putExtra("known", true).putExtra("visible", visible);
    }
}
