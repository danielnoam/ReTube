package com.newtube.mobile.subgen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class SubCueTest {
    @Test
    public void shortSegmentIsOneCue() {
        List<SubCue> cues = SubCue.fromSegment(1000, 3000, "  Hello   world ");
        assertEquals(1, cues.size());
        assertEquals("Hello world", cues.get(0).text);
        assertEquals(1000, cues.get(0).startMs);
        assertEquals(3000, cues.get(0).endMs);
    }

    @Test
    public void emptyTextOrZeroLengthMakesNothing() {
        assertTrue(SubCue.fromSegment(0, 1000, "   ").isEmpty());
        assertTrue(SubCue.fromSegment(0, 1000, null).isEmpty());
        assertTrue(SubCue.fromSegment(1000, 1000, "hi").isEmpty());
    }

    @Test
    public void longTextSplitsAtSpacesAndSharesTheTime() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append("word").append(i).append(' ');
        }
        List<SubCue> cues = SubCue.fromSegment(0, 10_000, sb.toString());
        assertTrue(cues.size() > 1);
        long cursor = 0;
        for (SubCue cue : cues) {
            assertTrue(cue.text.length() <= SubCue.MAX_CHARS);
            assertEquals(cursor, cue.startMs);
            assertTrue(cue.endMs > cue.startMs);
            cursor = cue.endMs;
        }
        assertEquals(10_000, cursor);
    }

    @Test
    public void srtRoundTripKeepsHebrewAndTiming() {
        List<SubCue> cues = Arrays.asList(
                new SubCue(0, 1500, "שלום לכולם"),
                new SubCue(3_723_004, 3_725_000, "Line one\nLine two"));
        String srt = SubCue.toSrt(cues);
        assertTrue(srt.contains("01:02:03,004 --> 01:02:05,000"));
        List<SubCue> back = SubCue.parseSrt(srt);
        assertEquals(2, back.size());
        assertEquals("שלום לכולם", back.get(0).text);
        assertEquals(1500, back.get(0).endMs);
        assertEquals("Line one\nLine two", back.get(1).text);
        assertEquals(3_723_004, back.get(1).startMs);
    }

    @Test
    public void atFindsTheCueShowingNow() {
        List<SubCue> cues = Arrays.asList(new SubCue(0, 1000, "a"), new SubCue(2000, 3000, "b"),
                new SubCue(3000, 4000, "c"));
        assertEquals("a", SubCue.at(cues, 0).text);
        assertNull(SubCue.at(cues, 1500)); // gap
        assertEquals("b", SubCue.at(cues, 2999).text);
        assertEquals("c", SubCue.at(cues, 3000).text);
        assertNull(SubCue.at(cues, 4000));
        assertNull(SubCue.at(cues, -5));
    }
}
