package com.newtube.mobile.ui.playback;

/**
 * NEWTUBE(ear detection): turns the stream of {@link AirPodsAdvert}s into two events, a bud came
 * out ({@link #REMOVED}) and the buds are back in ({@link #BACK}). Pure logic, unit-tested in
 * {@code EarDetectionTrackerTest}; {@link EarDetectionMonitor} feeds it from the scanner.
 *
 * <ul>
 *   <li><b>Only your own buds.</b> Everyone's AirPods advertise. Messages weaker than
 *       {@link #MIN_RSSI} (further than about a metre) are dropped, and the tracker locks onto the
 *       first pair it sees with a bud in an ear (model and colour, which stay put while the
 *       Bluetooth address rotates) and ignores every other pair after that.</li>
 *   <li><b>No flicker.</b> A new number of buds in ears counts only once two messages in a row
 *       agree.</li>
 *   <li><b>Back means all of them.</b> Out of two buds, take one out and put it back: BACK. Take
 *       both out and put one back: nothing, since that may be someone handing a bud over.</li>
 * </ul>
 */
public final class EarDetectionTracker {
    public static final int NONE = 0;
    public static final int REMOVED = 1;
    public static final int BACK = 2;

    /** dBm. Buds in your ears, next to the phone in your hand or pocket, read about -40 to -60. */
    public static final int MIN_RSSI = -67;
    /** The locked pair went quiet this long (back in the case, out of range): lock again. */
    static final long LOCK_TIMEOUT_MS = 30_000;

    private static final int UNKNOWN = -1;

    private int mLockedKey;
    private boolean mLocked;
    private long mLastSeenMs;
    private int mStable = UNKNOWN;
    private int mCandidate = UNKNOWN;
    /** How many buds were in before the last REMOVED; UNKNOWN while nothing is out. */
    private int mRemovedFrom = UNKNOWN;

    /** Forget everything, as when the scan starts again. */
    public void reset() {
        mLocked = false;
        mStable = UNKNOWN;
        mCandidate = UNKNOWN;
        mRemovedFrom = UNKNOWN;
    }

    /** One advertisement; returns {@link #NONE}, {@link #REMOVED} or {@link #BACK}. */
    public int onAdvert(AirPodsAdvert advert, int rssi, long nowMs) {
        if (advert == null || rssi < MIN_RSSI) {
            return NONE;
        }
        if (mLocked && nowMs - mLastSeenMs > LOCK_TIMEOUT_MS) {
            reset();
        }
        if (!mLocked) {
            if (advert.budsInEars == 0) {
                return NONE; // nothing to follow yet: buds on the table or in someone's hand
            }
            mLocked = true;
            mLockedKey = advert.deviceKey;
        } else if (advert.deviceKey != mLockedKey) {
            return NONE;
        }
        mLastSeenMs = nowMs;

        int count = advert.budsInEars;
        if (mStable == UNKNOWN) {
            mStable = count;
            mCandidate = UNKNOWN;
            return NONE;
        }
        if (count == mStable) {
            mCandidate = UNKNOWN;
            return NONE;
        }
        if (count != mCandidate) {
            mCandidate = count; // first sighting; wait for a second one
            return NONE;
        }
        int before = mStable;
        mStable = count;
        mCandidate = UNKNOWN;

        if (count < before) {
            if (mRemovedFrom == UNKNOWN) {
                mRemovedFrom = before;
            }
            return REMOVED;
        }
        if (mRemovedFrom != UNKNOWN && count >= mRemovedFrom) {
            mRemovedFrom = UNKNOWN;
            return BACK;
        }
        return NONE;
    }
}
