package com.ft.sdk;

import android.app.Activity;
import android.app.Fragment;
import android.view.KeyEvent;
import android.view.Window;

import com.ft.sdk.garble.gesture.NoOpWindowCallback;
import com.ft.sdk.garble.gesture.WindowCallbackTracker;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.powermock.reflect.Whitebox;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 31)
public class FTLifecycleCallbackReleaseTest {
    @After public void resetConfig() {
        Whitebox.setInternalState(FTRUMConfigManager.get(), "config", (Object) null);
    }

    @Test public void detachesFragmentCallbacksFromAllRegisteredActivitiesEvenAfterConfigChanges() {
        AtomicInteger calls = new AtomicInteger();
        FTRUMConfig config = new FTRUMConfig().setRumAppId("test").setEnableTraceUserViewInFragment(true)
                .setViewFragmentTrackingHandler(fragment -> {
                    calls.incrementAndGet();
                    return null;
                });
        Whitebox.setInternalState(FTRUMConfigManager.get(), "config", config);
        Activity first = Robolectric.buildActivity(Activity.class).setup().get();
        Activity second = Robolectric.buildActivity(Activity.class).setup().get();
        FTFragmentLifecycleHelper helper = new FTFragmentLifecycleHelper();
        helper.register(first);
        helper.register(first);
        helper.register(second);
        first.getFragmentManager().beginTransaction().add(new Fragment(), "before").commitNow();
        assertEquals(2, calls.get()); // Created and Resumed, once each.

        config.setEnableTraceUserViewInFragment(false);
        helper.unregister(first);
        first.getFragmentManager().beginTransaction().add(new Fragment(), "after-stop").commitNow();
        assertEquals(2, calls.get());
        helper.release();
        config.setEnableTraceUserViewInFragment(true);
        helper.register(second);
        second.getFragmentManager().beginTransaction().add(new Fragment(), "after-release").commitNow();
        assertEquals(2, calls.get());
    }

    @Test public void restoresOwnedWindowsAndDisablesTrackingBeneathAHostWrapper() {
        AtomicInteger keyHandlers = new AtomicInteger();
        FTRUMConfig config = new FTRUMConfig().setRumAppId("test").setActionTrackingHandler(action -> {
            keyHandlers.incrementAndGet();
            return null;
        });
        Whitebox.setInternalState(FTRUMConfigManager.get(), "config", config);
        Window first = Robolectric.buildActivity(Activity.class).setup().get().getWindow();
        Window second = Robolectric.buildActivity(Activity.class).setup().get().getWindow();
        Window.Callback original = first.getCallback();
        AtomicInteger hostKeys = new AtomicInteger();
        second.setCallback(new NoOpWindowCallback() {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                hostKeys.incrementAndGet();
                return true;
            }
        });
        WindowCallbackTracker tracker = new WindowCallbackTracker();
        tracker.startTrack(first);
        tracker.startTrack(second);
        Window.Callback installed = second.getCallback();
        tracker.startTrack(second);
        assertSame(installed, second.getCallback());
        Window.Callback outer = new NoOpWindowCallback() {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                return installed.dispatchKeyEvent(event);
            }
        };
        second.setCallback(outer);
        KeyEvent key = new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU);
        assertTrue(outer.dispatchKeyEvent(key));
        assertEquals(1, keyHandlers.get());
        tracker.release();
        assertSame(original, first.getCallback());
        assertSame(outer, second.getCallback());
        assertTrue(second.getCallback().dispatchKeyEvent(key));
        assertEquals(1, keyHandlers.get());
        assertEquals(2, hostKeys.get());
    }
}
