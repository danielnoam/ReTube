package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class AccountWatchLaterTest {
    private AccountWatchLater mWatchLater;
    private int mNotified;

    @Before
    public void setUp() {
        mWatchLater = new AccountWatchLater(null, null);
        mNotified = 0;
        mWatchLater.addListener(mListener);
    }

    private final AccountWatchLater.Listener mListener = () -> mNotified++;

    private static List<String> ids(int from, int count) {
        List<String> ids = new ArrayList<>();
        for (int i = from; i < from + count; i++) {
            ids.add("v" + i);
        }
        return ids;
    }

    @Test
    public void nothingKnownBeforeARead() {
        assertNull(mWatchLater.isSaved("v1"));
        assertNull(mWatchLater.isSaved(null));
    }

    @Test
    public void aWholeListAnswersBothWays() {
        long[] loadedAt = {-1};
        mWatchLater.begin(5, startedAt -> loadedAt[0] = startedAt);
        assertTrue(mWatchLater.addPage(ids(0, 100), true));
        assertNull("not known until the read ends", mWatchLater.isSaved("v1"));
        assertFalse(mWatchLater.addPage(ids(100, 30), false));

        assertEquals(Boolean.TRUE, mWatchLater.isSaved("v0"));
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("v129"));
        assertEquals(Boolean.FALSE, mWatchLater.isSaved("other"));
        assertEquals(5, loadedAt[0]);
        assertEquals(1, mNotified);
    }

    @Test
    public void aListPastTheCapStopsAndOnlyKnowsWhatItRead() {
        mWatchLater.begin(0, null);
        int pages = 0;
        boolean more = true;
        while (more) {
            more = mWatchLater.addPage(ids(pages * 100, 100), true);
            pages++;
        }
        assertEquals(AccountWatchLater.MAX_VIDEOS / 100, pages);
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("v999"));
        assertNull("past the cap is unknown, not unsaved", mWatchLater.isSaved("v1000"));
    }

    @Test
    public void aPageThatCrossesTheCapIsCutOff() {
        mWatchLater.begin(0, null);
        assertTrue(mWatchLater.addPage(ids(0, 950), true));
        assertFalse(mWatchLater.addPage(ids(950, 100), false));
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("v999"));
        assertNull(mWatchLater.isSaved("v1000"));
    }

    @Test
    public void repeatedIdsCountOnce() {
        mWatchLater.begin(0, null);
        assertFalse(mWatchLater.addPage(Arrays.asList("a", "a", "b"), false));
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("a"));
        assertEquals(Boolean.FALSE, mWatchLater.isSaved("c"));
    }

    @Test
    public void resetForgetsTheListAndDropsAReadUnderWay() {
        mWatchLater.begin(0, null);
        mWatchLater.addPage(Arrays.asList("a"), false);
        mWatchLater.reset();
        assertNull(mWatchLater.isSaved("a"));
        assertEquals(2, mNotified);

        mWatchLater.begin(0, null);
        mWatchLater.reset();
        assertFalse("a page after a reset belongs to no read", mWatchLater.addPage(Arrays.asList("b"), false));
        assertNull(mWatchLater.isSaved("b"));
    }

    @Test
    public void anEmptyFirstPageIsUnknownNotNothingSaved() {
        // At a cold start the read could go out before the account's auth was set and come back
        // empty: that must not mark every card unsaved.
        mWatchLater.begin(0, null);
        assertFalse(mWatchLater.addPage(new ArrayList<>(), false));
        assertNull(mWatchLater.isSaved("a"));
        assertEquals(0, mNotified);
    }

    @Test
    public void anEmptyFirstPageKeepsTheLastGoodList() {
        mWatchLater.begin(0, null);
        mWatchLater.addPage(Arrays.asList("a"), false);
        mWatchLater.begin(1, null);
        assertFalse(mWatchLater.addPage(new ArrayList<>(), true));
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("a"));
    }

    @Test
    public void anEmptyLaterPageEndsTheRead() {
        mWatchLater.begin(0, null);
        assertTrue(mWatchLater.addPage(Arrays.asList("a"), true));
        assertFalse(mWatchLater.addPage(new ArrayList<>(), false));
        assertEquals(Boolean.TRUE, mWatchLater.isSaved("a"));
        assertEquals(Boolean.FALSE, mWatchLater.isSaved("b"));
    }
}
