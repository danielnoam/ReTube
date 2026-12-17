package com.newtube.mobile.summary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.newtube.mobile.downloads.SubtitleTrack;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class AiServiceTest {
    private static final String BASE = "https://www.youtube.com/api/timedtext?v=abc&fmt=ttml";

    @Test
    public void detectsTheServiceFromTheKey() {
        assertEquals(AiService.CLAUDE, AiService.detect("sk-ant-api03-abc"));
        assertEquals(AiService.GEMINI, AiService.detect(" AIzaSyAbc "));
        assertEquals(AiService.OPENROUTER, AiService.detect("sk-or-v1-abc"));
        assertEquals(AiService.GROQ, AiService.detect("gsk_abc"));
        assertEquals(AiService.OPENAI, AiService.detect("sk-proj-abc"));
        assertNull(AiService.detect("something-else"));
        assertNull(AiService.detect(null));
    }

    @Test
    public void idsRoundTrip() {
        for (AiService service : AiService.values()) {
            assertEquals(service, AiService.fromId(service.id));
        }
        assertNull(AiService.fromId("auto"));
    }

    private static SubtitleTrack track(String lang, String type) {
        return SubtitleTrack.of(lang, lang, type, true, BASE + "&lang=" + lang + (type != null ? "&kind=" + type : ""));
    }

    @Test
    public void picksTheCreatorsCaptionsInTheSpokenLanguage() {
        SubtitleTrack picked = Summarizer.pickTrack(Arrays.asList(
                track("en", null), track("de-DE", null), track("de", "asr")));
        assertEquals("de-DE", picked.language);
        assertEquals(SubtitleTrack.KIND_MANUAL, picked.kind);
    }

    @Test
    public void fallsBackToTheFirstManualThenTheAutoTrack() {
        assertEquals("en", Summarizer.pickTrack(Arrays.asList(track("en", null), track("fr", "asr"))).language);
        assertEquals(SubtitleTrack.KIND_AUTO, Summarizer.pickTrack(Collections.singletonList(track("fr", "asr"))).kind);
        assertNull(Summarizer.pickTrack(Collections.<SubtitleTrack>emptyList()));
    }
}
