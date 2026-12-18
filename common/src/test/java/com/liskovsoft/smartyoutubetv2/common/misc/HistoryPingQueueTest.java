package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** RETUBE(history): a ping made while another is in flight is sent after it, not dropped. */
public class HistoryPingQueueTest {
    @Test
    public void firstPingIsSentRightAway() {
        HistoryPingQueue<String> queue = new HistoryPingQueue<>();

        assertEquals("a@0", queue.offer("a", "a@0", 0));
    }

    @Test
    public void nextVideosFirstPingWaitsForThePreviousEndPing() {
        HistoryPingQueue<String> queue = new HistoryPingQueue<>();
        queue.offer("a", "a@end", 0);

        assertNull(queue.offer("b", "b@3", 800));
        assertEquals("b@3", queue.next(2_000));
        assertNull(queue.next(3_000));
        assertEquals("c@3", queue.offer("c", "c@3", 4_000));
    }

    @Test
    public void laterPingForTheSameVideoReplacesItsWaitingOne() {
        HistoryPingQueue<String> queue = new HistoryPingQueue<>();
        queue.offer("a", "a@end", 0);
        queue.offer("b", "b@3", 10);
        queue.offer("c", "c@3", 20);
        queue.offer("b", "b@60", 30);

        assertEquals(2, queue.pendingCount());
        assertEquals("b@60", queue.next(40));
        assertEquals("c@3", queue.next(50));
        assertNull(queue.next(60));
    }

    @Test
    public void stuckPingStopsHoldingOthersBack() {
        HistoryPingQueue<String> queue = new HistoryPingQueue<>();
        queue.offer("a", "a@0", 0);

        assertNull(queue.offer("b", "b@3", HistoryPingQueue.STUCK_MS));
        assertEquals("c@3", queue.offer("c", "c@3", HistoryPingQueue.STUCK_MS + 1));
    }

    @Test
    public void accountChangeDropsWaitingPings() {
        HistoryPingQueue<String> queue = new HistoryPingQueue<>();
        queue.offer("a", "a@0", 0);
        queue.offer("b", "b@3", 10);

        queue.clearPending();

        assertNull(queue.next(20));
        assertEquals("c@3", queue.offer("c", "c@3", 30));
    }
}
