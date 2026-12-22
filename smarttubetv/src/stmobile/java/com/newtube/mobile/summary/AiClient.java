package com.newtube.mobile.summary;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * One request to an AI service and its answer's text, for each {@link AiService.Wire}. Building the
 * request and reading the answer are separate, pure steps ({@link #build}, {@link #readText}) so
 * both are unit-tested without a network.
 *
 * <p>Plain HTTP rather than each vendor's SDK: three wire formats in one small class, and no new
 * dependency. The key goes only in the header the service asks for, and is never logged.</p>
 */
final class AiClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    /** The Claude API version these requests are written for. */
    static final String ANTHROPIC_VERSION = "2026-10-21";
    /** Room for the answer; models stop well short of it. */
    static final int MAX_TOKENS = 16_000;
    /** How much of an error body is kept for the sheet. */
    private static final int DETAIL_CHARS = 200;

    static final class Call {
        final String url;
        final Map<String, String> headers;
        final String body;

        Call(String url, Map<String, String> headers, String body) {
            this.url = url;
            this.headers = headers;
            this.body = body;
        }
    }

    private AiClient() {
    }

    static Call build(AiService service, String baseUrl, String model, String key, String system, String user) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        Map<String, String> headers = new LinkedHashMap<>();
        try {
            switch (service.wire) {
                case GEMINI: {
                    headers.put("x-goog-api-key", key);
                    JSONObject body = new JSONObject()
                            .put("systemInstruction", new JSONObject().put("parts",
                                    new JSONArray().put(new JSONObject().put("text", system))))
                            .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                                    .put("parts", new JSONArray().put(new JSONObject().put("text", user)))))
                            .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
                    return new Call(base + "/models/" + model + ":generateContent", headers, body.toString());
                }
                case CLAUDE: {
                    headers.put("x-api-key", key);
                    headers.put("anthropic-version", ANTHROPIC_VERSION);
                    JSONObject body = new JSONObject()
                            .put("model", model)
                            .put("max_tokens", MAX_TOKENS)
                            .put("system", system)
                            .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", user)));
                    if (claudeTakesEffort(model)) {
                        // A summary is a simple task: low effort answers faster and spends less.
                        body.put("output_config", new JSONObject().put("effort", "low"));
                    }
                    if (claudeTakesFallbacks(model)) {
                        // If a safety check declines on this model, the API retries on a suitable one.
                        headers.put("anthropic-beta", "server-side-fallback-2026-07-01");
                        body.put("fallbacks", "default");
                    }
                    return new Call(base + "/messages", headers, body.toString());
                }
                case OPENAI:
                default: {
                    headers.put("Authorization", "Bearer " + key);
                    JSONObject body = new JSONObject()
                            .put("model", model)
                            .put("messages", new JSONArray()
                                    .put(new JSONObject().put("role", "system").put("content", system))
                                    .put(new JSONObject().put("role", "user").put("content", user)));
                    if (service == AiService.OPENAI) {
                        // Not every compatible service takes it; the answer is read leniently anyway.
                        body.put("response_format", new JSONObject().put("type", "json_object"));
                    }
                    return new Call(base + "/chat/completions", headers, body.toString());
                }
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Claude models that take {@code output_config.effort}; older ones (Haiku 4.5) reject it. */
    static boolean claudeTakesEffort(String model) {
        return model.matches("claude-(opus|sonnet|haiku|fable|mythos)-5.*")
                || model.matches("claude-opus-4-[5-8].*") || model.matches("claude-sonnet-4-6.*");
    }

    /** Claude models whose refusals can fall back server-side. */
    static boolean claudeTakesFallbacks(String model) {
        return model.matches("claude-(opus|fable|mythos)-5.*") || model.matches("claude-sonnet-5-5.*");
    }

    /** Sends {@code call} and returns the answer's text. */
    static String run(OkHttpClient client, AiService service, Call call) throws SummaryException {
        Request.Builder request = new Request.Builder().url(call.url).post(RequestBody.create(call.body, JSON));
        for (Map.Entry<String, String> header : call.headers.entrySet()) {
            request.header(header.getKey(), header.getValue());
        }
        String body;
        int code;
        try (Response response = client.newCall(request.build()).execute()) {
            ResponseBody responseBody = response.body();
            body = responseBody != null ? responseBody.string() : "";
            code = response.code();
        } catch (IOException | IllegalArgumentException e) {
            throw new SummaryException(SummaryException.Problem.NETWORK);
        }
        if (code < 200 || code >= 300) {
            throw httpError(code, body);
        }
        return readText(service, body);
    }

    static SummaryException httpError(int code, @Nullable String body) {
        String message = errorMessage(body);
        String lower = message != null ? message.toLowerCase(java.util.Locale.ROOT) : "";
        if (code == 401 || code == 403 || lower.contains("api key not valid") || lower.contains("api_key_invalid")
                || lower.contains("invalid api key") || lower.contains("invalid x-api-key")) {
            return new SummaryException(SummaryException.Problem.BAD_KEY);
        }
        if (code == 429 || code == 529 || lower.contains("quota")) {
            return new SummaryException(SummaryException.Problem.QUOTA);
        }
        if (code == 404 || (lower.contains("model") && (lower.contains("not found") || lower.contains("does not exist")))) {
            return new SummaryException(SummaryException.Problem.BAD_MODEL, message);
        }
        String detail = message != null ? message : "HTTP " + code;
        return new SummaryException(SummaryException.Problem.SERVICE,
                detail.length() > DETAIL_CHARS ? detail.substring(0, DETAIL_CHARS) + "..." : detail);
    }

    /** {@code error.message} (every service here), or {@code message}; null when the body has none. */
    @Nullable
    static String errorMessage(@Nullable String body) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(body);
            JSONObject error = json.optJSONObject("error");
            String message = error != null ? error.optString("message", null) : json.optString("message", null);
            return message != null && !message.isEmpty() ? message : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /** The answer's text from a successful response body. */
    static String readText(AiService service, String body) throws SummaryException {
        try {
            JSONObject json = new JSONObject(body);
            StringBuilder text = new StringBuilder();
            switch (service.wire) {
                case GEMINI: {
                    JSONArray candidates = json.optJSONArray("candidates");
                    JSONObject candidate = candidates != null ? candidates.optJSONObject(0) : null;
                    if (candidate == null) {
                        JSONObject feedback = json.optJSONObject("promptFeedback");
                        throw new SummaryException(feedback != null && feedback.has("blockReason")
                                ? SummaryException.Problem.DECLINED : SummaryException.Problem.BAD_ANSWER);
                    }
                    if ("SAFETY".equals(candidate.optString("finishReason"))
                            || "PROHIBITED_CONTENT".equals(candidate.optString("finishReason"))) {
                        throw new SummaryException(SummaryException.Problem.DECLINED);
                    }
                    JSONObject content = candidate.optJSONObject("content");
                    JSONArray parts = content != null ? content.optJSONArray("parts") : null;
                    for (int i = 0; parts != null && i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part != null && !part.optBoolean("thought", false)) {
                            text.append(part.optString("text", ""));
                        }
                    }
                    break;
                }
                case CLAUDE: {
                    if ("refusal".equals(json.optString("stop_reason"))) {
                        throw new SummaryException(SummaryException.Problem.DECLINED);
                    }
                    JSONArray content = json.optJSONArray("content");
                    for (int i = 0; content != null && i < content.length(); i++) {
                        JSONObject block = content.optJSONObject(i);
                        if (block != null && "text".equals(block.optString("type"))) {
                            text.append(block.optString("text", ""));
                        }
                    }
                    break;
                }
                case OPENAI:
                default: {
                    JSONArray choices = json.optJSONArray("choices");
                    JSONObject choice = choices != null ? choices.optJSONObject(0) : null;
                    JSONObject message = choice != null ? choice.optJSONObject("message") : null;
                    if (choice != null && "content_filter".equals(choice.optString("finish_reason"))
                            || message != null && !message.isNull("refusal") && message.has("refusal")) {
                        throw new SummaryException(SummaryException.Problem.DECLINED);
                    }
                    if (message != null && !message.isNull("content")) {
                        text.append(message.optString("content", ""));
                    }
                    break;
                }
            }
            if (text.toString().trim().isEmpty()) {
                throw new SummaryException(SummaryException.Problem.BAD_ANSWER);
            }
            return text.toString();
        } catch (JSONException e) {
            throw new SummaryException(SummaryException.Problem.BAD_ANSWER);
        }
    }
}
