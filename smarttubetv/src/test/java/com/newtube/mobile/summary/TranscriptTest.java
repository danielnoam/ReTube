package com.newtube.mobile.summary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.newtube.mobile.downloads.SrtWriter;

import org.junit.Test;

import java.util.List;

public class TranscriptTest {
    private static List<SrtWriter.Cue> cues(String body) {
        return SrtWriter.readCues("WEBVTT\n\n" + body, false);
    }

    @Test
    public void groupsCuesIntoTimedParagraphs() {
        Transcript.Text text = Transcript.build(cues(
                "00:00:01.000 --> 00:00:03.000\nHello there\n\n"
                        + "00:00:05.000 --> 00:00:07.000\n<i>general</i> idea\n\n"
                        + "00:00:40.000 --> 00:00:42.000\nSecond part\n\n"
                        + "01:02:03.000 --> 01:02:05.000\nLate\n"), 10_000);
        assertFalse(text.shortened);
        assertEquals("[0:01] Hello there general idea\n[0:40] Second part\n[1:02:03] Late", text.text.trim());
    }

    @Test
    public void thinsEvenlyToFit() {
        StringBuilder vtt = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            vtt.append(String.format("00:%02d:00.000 --> 00:%02d:05.000\nparagraph number %d\n\n", i, i, i));
        }
        Transcript.Text full = Transcript.build(cues(vtt.toString()), 100_000);
        Transcript.Text thin = Transcript.build(cues(vtt.toString()), full.text.length() / 2);
        assertTrue(thin.shortened);
        assertTrue(thin.text.length() <= full.text.length() / 2);
        assertTrue(thin.text.contains("paragraph number 0"));
        assertTrue(thin.text.contains("paragraph number 18"));
    }

    @Test
    public void noWordsIsNoTranscript() {
        assertNull(Transcript.build(cues("00:00:01.000 --> 00:00:02.000\n\n"), 1000));
    }

    @Test
    public void formatsTimes() {
        assertEquals("0:00", Transcript.time(0));
        assertEquals("9:05", Transcript.time(545_000_000L));
        assertEquals("1:00:00", Transcript.time(3_600_000_000L));
    }
}
