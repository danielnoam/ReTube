package com.newtube.mobile.ui.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** AirPodsAdvert (the status byte) and EarDetectionTracker (when to pause and play again). */
public class EarDetectionTest {
    private static final int NEAR = -50;

    /** A proximity-pairing message: type, length, prefix, model (2), status, then the rest. */
    private static byte[] message(int model, int status, int color) {
        byte[] data = new byte[27];
        data[0] = 0x07;
        data[1] = 0x19;
        data[2] = 0x01;
        data[3] = (byte) (model >> 8);
        data[4] = (byte) model;
        data[5] = (byte) status;
        data[9] = (byte) color;
        return data;
    }

    private static AirPodsAdvert pods(int status) {
        return AirPodsAdvert.parse(message(0x0E20, status, 0x00));
    }

    @Test
    public void countsBudsInEarsFromStatusBits() {
        assertEquals(0, pods(0x01).budsInEars);
        assertEquals(1, pods(0x02).budsInEars);
        assertEquals(1, pods(0x08).budsInEars);
        assertEquals(2, pods(0x2B).budsInEars); // both in, plus unrelated bits
    }

    @Test
    public void rejectsOtherMessages() {
        assertNull(AirPodsAdvert.parse(null));
        assertNull(AirPodsAdvert.parse(new byte[] {0x07, 0x19, 0x01}));
        byte[] other = message(0x0E20, 0x0B, 0);
        other[0] = 0x10; // "nearby info", sent by iPhones
        assertNull(AirPodsAdvert.parse(other));
    }

    @Test
    public void keyFollowsModelAndColor() {
        assertEquals(pods(0x0B).deviceKey, pods(0x01).deviceKey);
        assertNotEquals(pods(0x0B).deviceKey, AirPodsAdvert.parse(message(0x1420, 0x0B, 0)).deviceKey);
        assertNotEquals(pods(0x0B).deviceKey, AirPodsAdvert.parse(message(0x0E20, 0x0B, 1)).deviceKey);
    }

    @Test
    public void oneBudOutThenBackIn() {
        EarDetectionTracker t = new EarDetectionTracker();
        long now = 0;
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x0A), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x02), NEAR, now += 500)); // one sighting
        assertEquals(EarDetectionTracker.REMOVED, t.onAdvert(pods(0x02), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x0A), NEAR, now += 500));
        assertEquals(EarDetectionTracker.BACK, t.onAdvert(pods(0x0A), NEAR, now += 500));
    }

    @Test
    public void singleGlitchIsIgnored() {
        EarDetectionTracker t = new EarDetectionTracker();
        long now = 0;
        t.onAdvert(pods(0x0A), NEAR, now += 500);
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x02), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x0A), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x0A), NEAR, now += 500));
    }

    @Test
    public void bothOutThenOneBackIsNotBack() {
        EarDetectionTracker t = new EarDetectionTracker();
        long now = 0;
        t.onAdvert(pods(0x0A), NEAR, now += 500);
        t.onAdvert(pods(0x00), NEAR, now += 500);
        assertEquals(EarDetectionTracker.REMOVED, t.onAdvert(pods(0x00), NEAR, now += 500));
        t.onAdvert(pods(0x02), NEAR, now += 500);
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x02), NEAR, now += 500));
        t.onAdvert(pods(0x0A), NEAR, now += 500);
        assertEquals(EarDetectionTracker.BACK, t.onAdvert(pods(0x0A), NEAR, now += 500));
    }

    @Test
    public void otherPeoplesBudsAreIgnored() {
        EarDetectionTracker t = new EarDetectionTracker();
        AirPodsAdvert stranger = AirPodsAdvert.parse(message(0x1420, 0x00, 0));
        long now = 0;
        t.onAdvert(pods(0x0A), NEAR, now += 500);
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(stranger, NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(stranger, NEAR, now += 500));
        // Same model and colour but across the room: too weak.
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x00), -85, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x00), -85, now += 500));
    }

    @Test
    public void budsOnTheTableDoNotLock() {
        EarDetectionTracker t = new EarDetectionTracker();
        long now = 0;
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x00), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x00), NEAR, now += 500));
        assertEquals(EarDetectionTracker.NONE, t.onAdvert(pods(0x00), NEAR, now += 500));
    }

    @Test
    public void relocksAfterTheLockedPairGoesQuiet() {
        EarDetectionTracker t = new EarDetectionTracker();
        AirPodsAdvert other = AirPodsAdvert.parse(message(0x1420, 0x0A, 0));
        AirPodsAdvert otherOneOut = AirPodsAdvert.parse(message(0x1420, 0x02, 0));
        long now = 0;
        t.onAdvert(pods(0x0A), NEAR, now);
        now += EarDetectionTracker.LOCK_TIMEOUT_MS + 1;
        t.onAdvert(other, NEAR, now += 500);
        t.onAdvert(otherOneOut, NEAR, now += 500);
        assertEquals(EarDetectionTracker.REMOVED, t.onAdvert(otherOneOut, NEAR, now += 500));
    }
}
