package com.newtube.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/** Settings › Developer: a recording is a five-minute window that survives a restart, and only that. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class DevLoggingTest {
    private Context mContext;

    @Before
    public void reset() {
        mContext = RuntimeEnvironment.getApplication();
        mContext.getSharedPreferences("developer_logging", Context.MODE_PRIVATE).edit().clear().commit();
        DevLogging.resetForTest();
        DevLogging.init(mContext);
    }

    @Test
    public void offUntilStarted() {
        assertFalse(DevLogging.isRecording());
        assertFalse(DevLogging.isOn(DevLogging.CARDS));
    }

    @Test
    public void recordingIsAFiveMinuteWindowThatSurvivesARestart() {
        DevLogging.setRecording(true);
        assertTrue(DevLogging.isRecording());
        long left = DevLogging.remainingMs();
        assertTrue(left > DevLogging.WINDOW_MS - 2_000 && left <= DevLogging.WINDOW_MS);
        assertEquals("5:00", DevLogging.remainingText());

        DevLogging.resetForTest(); // the app is closed and opened again inside the window
        DevLogging.init(mContext);
        assertTrue(DevLogging.isRecording());

        DevLogging.setRecording(false);
        assertFalse(DevLogging.isRecording());
    }

    @Test
    public void aWindowThatEndedWhileTheAppWasClosedStartsOff() {
        mContext.getSharedPreferences("developer_logging", Context.MODE_PRIVATE).edit()
                .putLong("record_until", System.currentTimeMillis() - 1).commit();
        DevLogging.resetForTest();
        DevLogging.init(mContext);
        assertFalse(DevLogging.isRecording());
        assertEquals(0, DevLogging.remainingMs());
    }

    @Test
    public void onlyTheChosenKindsRecordAndTheChoiceIsKept() {
        assertTrue(DevLogging.isChosen(DevLogging.CARDS)); // the default
        DevLogging.setChosen(DevLogging.CARDS, false);
        DevLogging.setChosen(DevLogging.FEED, true);
        DevLogging.setRecording(true);
        assertFalse(DevLogging.isOn(DevLogging.CARDS));
        assertTrue(DevLogging.isOn(DevLogging.FEED));
        assertFalse(DevLogging.isOn(DevLogging.NETWORK));

        DevLogging.resetForTest();
        DevLogging.init(mContext);
        assertTrue(DevLogging.isChosen(DevLogging.FEED));
        assertFalse(DevLogging.isChosen(DevLogging.CARDS));

        DevLogging.setRecording(false);
        assertFalse(DevLogging.isOn(DevLogging.FEED));
    }
}
