package com.liskovsoft.smartyoutubetv2.common.misc;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RETUBE(history): one watch-time ping in flight at a time, and none lost while one is.
 *
 * <p>A ping used to be dropped whenever the previous one was still running. On autoplay the
 * previous video's end-of-play ping is still on the wire (/player sync + two tracking calls; seconds
 * on mobile data) when the next video's first ping fires, so that one was dropped - and with no
 * pause or seek in a PiP window, nothing else saved the video until a 3-minute tick. A process
 * killed before then left it out of History (upstream newtube issue #187).
 *
 * <p>Now a ping that arrives while one runs waits, keyed by video: a newer ping for the same video
 * replaces its waiting one (the later position wins), pings for other videos keep their order.
 * Not thread-confined: callers arrive from the main thread and from account changes.
 */
public final class HistoryPingQueue<T> {
    /** A ping still unanswered after this long no longer holds the others back. */
    static final long STUCK_MS = 60_000;
    private final Map<String, T> mPending = new LinkedHashMap<>();
    private boolean mBusy;
    private long mSentAtMs;

    /** The ping to send now, or null when it was queued behind the one in flight. */
    public synchronized T offer(String videoId, T ping, long nowMs) {
        if (!mBusy || nowMs - mSentAtMs > STUCK_MS) {
            mBusy = true;
            mSentAtMs = nowMs;
            return ping;
        }

        mPending.put(videoId, ping);
        return null;
    }

    /** The ping in flight finished (or failed): the next one to send, or null when none waits. */
    public synchronized T next(long nowMs) {
        Iterator<T> it = mPending.values().iterator();
        if (!it.hasNext()) {
            mBusy = false;
            return null;
        }

        T ping = it.next();
        it.remove();
        mSentAtMs = nowMs;
        return ping;
    }

    /** Waiting pings belong to the account they were made on: drop them. The one in flight stays busy. */
    public synchronized void clearPending() {
        mPending.clear();
    }

    public synchronized int pendingCount() {
        return mPending.size();
    }
}
