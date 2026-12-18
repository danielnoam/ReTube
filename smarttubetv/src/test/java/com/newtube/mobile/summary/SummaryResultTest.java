package com.newtube.mobile.summary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class SummaryResultTest {
    @Test
    public void shortAnswerInsideProse() throws Exception {
        SummaryResult result = SummaryResult.parse("Sure! ```json\n{\"summary\": \"About X.\", \"worth\": \"you like X.\"}\n```",
                SummaryPrompt.MODE_SHORT, 0, "Google Gemini");
        assertEquals("About X.", result.summary);
        assertEquals("you like X.", result.worth);
        assertEquals("Google Gemini", result.madeBy);
    }

    @Test
    public void fullAnswerKeepsOnlyPointsInsideTheVideo() throws Exception {
        SummaryResult result = SummaryResult.parse("{\"overview\": \"O\", \"points\": ["
                        + "{\"time\": \"0:42\", \"text\": \"a\"}, {\"time\": \"[1:02:03]\", \"text\": \"b\"},"
                        + "{\"time\": 90, \"text\": \"c\"}, {\"time\": \"99:00:00\", \"text\": \"too late\"},"
                        + "{\"time\": \"soon\", \"text\": \"no time\"}], \"bottom_line\": \"B\"}",
                SummaryPrompt.MODE_FULL, 2 * 3600_000L, "Anthropic Claude");
        assertEquals("O", result.summary);
        assertEquals(3, result.points.size());
        assertEquals(42_000, result.points.get(0).timeMs);
        assertEquals(3723_000, result.points.get(1).timeMs);
        assertEquals(90_000, result.points.get(2).timeMs);
        assertEquals("B", result.bottomLine);
    }

    @Test
    public void noSummaryIsABadAnswer() {
        for (String answer : new String[] {"", "I can't help", "{\"worth\": \"x\"}"}) {
            try {
                SummaryResult.parse(answer, SummaryPrompt.MODE_SHORT, 0, "x");
                fail(answer);
            } catch (SummaryException e) {
                assertEquals(SummaryException.Problem.BAD_ANSWER, e.problem);
            }
        }
    }

    @Test
    public void roundTripsThroughTheCache() throws Exception {
        SummaryResult result = SummaryResult.parse("{\"overview\": \"O\", \"points\": [{\"time\": \"1:00\", \"text\": \"a\"}]}",
                SummaryPrompt.MODE_FULL, 0, "OpenAI");
        SummaryResult back = SummaryResult.fromJson(result.toJson());
        assertEquals(SummaryPrompt.MODE_FULL, back.mode);
        assertEquals("O", back.summary);
        assertEquals(60_000, back.points.get(0).timeMs);
        assertNull(back.bottomLine);
        assertEquals("OpenAI", back.madeBy);
        assertNull(SummaryResult.fromJson("{broken"));
    }
}
