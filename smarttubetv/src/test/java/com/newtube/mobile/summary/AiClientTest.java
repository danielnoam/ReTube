package com.newtube.mobile.summary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/** Requests and answers of the three wire formats (org.json needs Robolectric). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AiClientTest {
    @Test
    public void geminiRequest() throws Exception {
        AiClient.Call call = AiClient.build(AiService.GEMINI, AiService.GEMINI.defaultBaseUrl, "gemini-flash-latest",
                "AIzaKEY", "sys", "usr");
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent", call.url);
        assertEquals("AIzaKEY", call.headers.get("x-goog-api-key"));
        JSONObject body = new JSONObject(call.body);
        assertEquals("sys", body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"));
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"));
    }

    @Test
    public void claudeRequest() throws Exception {
        AiClient.Call call = AiClient.build(AiService.CLAUDE, "https://api.anthropic.com/v1/", "claude-opus-5-5",
                "sk-ant-KEY", "sys", "usr");
        assertEquals("https://api.anthropic.com/v1/messages", call.url);
        assertEquals("sk-ant-KEY", call.headers.get("x-api-key"));
        assertEquals(AiClient.ANTHROPIC_VERSION, call.headers.get("anthropic-version"));
        assertEquals("server-side-fallback-2026-07-01", call.headers.get("anthropic-beta"));
        JSONObject body = new JSONObject(call.body);
        assertEquals("sys", body.getString("system"));
        assertEquals("low", body.getJSONObject("output_config").getString("effort"));
        assertEquals("default", body.getString("fallbacks"));
        assertFalse(body.has("temperature"));
    }

    @Test
    public void claudeModelsWithoutEffortOrFallbacks() throws Exception {
        JSONObject haiku45 = new JSONObject(AiClient.build(AiService.CLAUDE, AiService.CLAUDE.defaultBaseUrl,
                "claude-haiku-4-5", "k", "s", "u").body);
        assertFalse(haiku45.has("output_config"));
        assertFalse(haiku45.has("fallbacks"));
        assertTrue(AiClient.claudeTakesEffort("claude-haiku-5-5"));
        assertFalse(AiClient.claudeTakesFallbacks("claude-haiku-5-5"));
        assertTrue(AiClient.claudeTakesFallbacks("claude-sonnet-5-5"));
        assertFalse(AiClient.claudeTakesFallbacks("claude-sonnet-5"));
    }

    @Test
    public void openAiStyleRequests() throws Exception {
        AiClient.Call openai = AiClient.build(AiService.OPENAI, AiService.OPENAI.defaultBaseUrl, "gpt-5-mini", "sk-KEY", "s", "u");
        assertEquals("https://api.openai.com/v1/chat/completions", openai.url);
        assertEquals("Bearer sk-KEY", openai.headers.get("Authorization"));
        assertTrue(new JSONObject(openai.body).has("response_format"));
        AiClient.Call groq = AiClient.build(AiService.GROQ, AiService.GROQ.defaultBaseUrl, "m", "gsk_KEY", "s", "u");
        assertFalse(new JSONObject(groq.body).has("response_format"));
    }

    @Test
    public void readsEachAnswer() throws Exception {
        assertEquals("{\"summary\":\"a\"}", AiClient.readText(AiService.GEMINI,
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hmm\",\"thought\":true},{\"text\":\"{\\\"summary\\\":\\\"a\\\"}\"}]}}]}"));
        assertEquals("hi", AiClient.readText(AiService.CLAUDE,
                "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"\"},{\"type\":\"text\",\"text\":\"hi\"}],\"stop_reason\":\"end_turn\"}"));
        assertEquals("yo", AiClient.readText(AiService.OPENROUTER,
                "{\"choices\":[{\"message\":{\"content\":\"yo\",\"refusal\":null},\"finish_reason\":\"stop\"}]}"));
    }

    @Test
    public void refusalsAreDeclined() {
        assertProblem(SummaryException.Problem.DECLINED, AiService.CLAUDE, "{\"content\":[],\"stop_reason\":\"refusal\"}");
        assertProblem(SummaryException.Problem.DECLINED, AiService.GEMINI, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        assertProblem(SummaryException.Problem.DECLINED, AiService.OPENAI,
                "{\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"no\"}}]}");
        assertProblem(SummaryException.Problem.BAD_ANSWER, AiService.OPENAI, "not json");
    }

    @Test
    public void httpErrors() {
        assertEquals(SummaryException.Problem.BAD_KEY, AiClient.httpError(401, null).problem);
        assertEquals(SummaryException.Problem.BAD_KEY, AiClient.httpError(400,
                "{\"error\":{\"message\":\"API key not valid. Please pass a valid API key.\"}}").problem);
        assertEquals(SummaryException.Problem.QUOTA, AiClient.httpError(429, "{}").problem);
        assertEquals(SummaryException.Problem.QUOTA, AiClient.httpError(529, "{}").problem);
        assertEquals(SummaryException.Problem.BAD_MODEL, AiClient.httpError(404, "{\"error\":{\"message\":\"no\"}}").problem);
        SummaryException other = AiClient.httpError(500, "{\"error\":{\"message\":\"Overloaded\"}}");
        assertEquals(SummaryException.Problem.SERVICE, other.problem);
        assertEquals("Overloaded", other.detail);
        assertEquals("HTTP 502", AiClient.httpError(502, "<html>").detail);
    }

    private static void assertProblem(SummaryException.Problem problem, AiService service, String body) {
        try {
            AiClient.readText(service, body);
            fail("expected " + problem);
        } catch (SummaryException e) {
            assertEquals(problem, e.problem);
        }
    }
}
