package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class WatchedWatchLaterTest {
    private Context mContext;

    /** The core's old switch, kept in memory. */
    private static class FakeSwitch implements WatchedWatchLater.LegacySwitch {
        boolean on;
        int turnedOff;

        FakeSwitch(boolean on) {
            this.on = on;
        }

        @Override
        public boolean isOn() {
            return on;
        }

        @Override
        public void turnOff() {
            on = false;
            turnedOff++;
        }
    }

    @Before
    public void setUp() {
        mContext = RuntimeEnvironment.getApplication();
        mContext.getSharedPreferences(WatchedWatchLater.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
        WatchedWatchLater.resetForTests();
    }

    private static Video video(String id, float percentWatched) {
        Video video = new Video();
        video.videoId = id;
        video.percentWatched = percentWatched;
        return video;
    }

    @Test
    public void offByDefault() {
        FakeSwitch legacy = new FakeSwitch(false);
        WatchedWatchLater watched = new WatchedWatchLater(mContext, legacy);

        assertEquals(WatchedWatchLater.OFF, watched.getThreshold());
        assertEquals(0, legacy.turnedOff);
    }

    @Test
    public void oldSwitchOnBecomes95AndIsTurnedOff() {
        FakeSwitch legacy = new FakeSwitch(true);
        WatchedWatchLater watched = new WatchedWatchLater(mContext, legacy);

        assertEquals(95, watched.getThreshold());
        assertFalse("the core must stop hiding watched videos in Watch later", legacy.on);
    }

    @Test
    public void chosenThresholdSurvivesTheOldSwitchComingBack() {
        new WatchedWatchLater(mContext, new FakeSwitch(false)).setThreshold(80);

        FakeSwitch restored = new FakeSwitch(true); // e.g. an old backup restored
        WatchedWatchLater watched = new WatchedWatchLater(mContext, restored);

        assertEquals(80, watched.getThreshold());
        assertFalse(restored.on);
    }

    /**
     * On a phone the core's prefs don't exist until the first screen opens (SplashPresenter), and
     * reading the old switch before that throws. Under JUnit the core skips that check, so this
     * fake throws as the phone does. Shipped once in a test build: the app crashed on every start.
     */
    @Test
    public void coreNotReadyYetDoesNotCrashAndMigratesLater() {
        WatchedWatchLater.LegacySwitch notReady = new WatchedWatchLater.LegacySwitch() {
            @Override
            public boolean isOn() {
                throw new IllegalStateException("Can't init MediaServiceData. GlobalPreferences isn't initialized yet.");
            }

            @Override
            public void turnOff() {
                throw new IllegalStateException("Can't init MediaServiceData. GlobalPreferences isn't initialized yet.");
            }
        };
        WatchedWatchLater early = new WatchedWatchLater(mContext, notReady);
        assertEquals(WatchedWatchLater.OFF, early.getThreshold());
        assertFalse("nothing written while the core isn't ready",
                mContext.getSharedPreferences(WatchedWatchLater.PREFS_NAME, Context.MODE_PRIVATE).contains("threshold"));

        // The core is ready now: the old switch still becomes 95%.
        FakeSwitch legacy = new FakeSwitch(true);
        WatchedWatchLater later = new WatchedWatchLater(mContext, legacy);
        assertEquals(95, later.getThreshold());
        assertFalse(legacy.on);
    }

    @Test
    public void sameInstanceMigratesOnceTheCoreIsReady() {
        final boolean[] ready = {false};
        FakeSwitch legacy = new FakeSwitch(true) {
            @Override
            public boolean isOn() {
                if (!ready[0]) {
                    throw new IllegalStateException("not ready");
                }
                return super.isOn();
            }
        };
        WatchedWatchLater watched = new WatchedWatchLater(mContext, legacy);
        assertEquals(WatchedWatchLater.OFF, watched.getThreshold());

        ready[0] = true;
        assertEquals(95, watched.getThreshold());
        assertFalse(legacy.on);
    }

    @Test
    public void watchedAtOrPastThreshold() {
        assertFalse(WatchedWatchLater.isWatched(100, WatchedWatchLater.OFF));
        assertFalse(WatchedWatchLater.isWatched(89.9f, 90));
        assertTrue(WatchedWatchLater.isWatched(90, 90));
        assertTrue(WatchedWatchLater.isWatched(100, WatchedWatchLater.TO_THE_END));
        assertFalse(WatchedWatchLater.isWatched(98.5f, WatchedWatchLater.TO_THE_END));
        assertFalse("never started", WatchedWatchLater.isWatched(-1, 80));
    }

    @Test
    public void cleanUpUses95WhileOff() {
        WatchedWatchLater watched = new WatchedWatchLater(mContext, new FakeSwitch(false));
        assertEquals(WatchedWatchLater.CLEAN_UP_DEFAULT, watched.getCleanUpThreshold());

        watched.setThreshold(80);
        assertEquals(80, watched.getCleanUpThreshold());
    }

    @Test
    public void removesOnlyPastThresholdAndNotLive() {
        WatchedWatchLater watched = new WatchedWatchLater(mContext, new FakeSwitch(false));
        assertFalse("off", watched.shouldRemove(video("a", 100)));

        watched.setThreshold(90);
        assertFalse(watched.shouldRemove(video("a", 50)));
        assertTrue(watched.shouldRemove(video("a", 95)));

        Video live = video("b", 100);
        live.isLive = true;
        assertFalse(watched.shouldRemove(live));
        assertFalse(watched.shouldRemove(null));
    }

    @Test
    public void localListLosesAWatchedVideoOnce() {
        WatchedWatchLater watched = new WatchedWatchLater(mContext, new FakeSwitch(false));
        watched.setThreshold(90);
        mContext.getSharedPreferences("newtube_watch_later", Context.MODE_PRIVATE).edit().clear().commit();
        LocalWatchLater.resetForTests();
        Video saved = video("abc", -1);
        saved.title = "Saved";
        saved.channelId = "UCchannel";
        LocalWatchLater.instance(mContext).add(saved);

        // Signed out (no account in tests): the phone's own list.
        watched.onProgressSaved(video("abc", 96));

        assertFalse(LocalWatchLater.instance(mContext).contains("abc"));
        assertFalse("handled for this session", watched.shouldRemove(video("abc", 100)));
    }
}
