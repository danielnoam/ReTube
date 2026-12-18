package com.newtube.mobile.summary;

import androidx.annotation.Nullable;

/**
 * The AI services a summary can come from, each under the person's own API key. Three ways of
 * talking to them ({@link Wire}): Gemini's and Claude's own APIs, and OpenAI's chat completions,
 * which OpenAI, OpenRouter, Groq and most other providers (a custom address) all accept.
 *
 * <p>The default model of each is only a starting point: Settings › AI summary › Model takes any
 * model the service offers.</p>
 */
public enum AiService {
    GEMINI("gemini", "Google Gemini", Wire.GEMINI,
            "https://generativelanguage.googleapis.com/v1beta", "gemini-flash-latest"),
    CLAUDE("claude", "Anthropic Claude", Wire.CLAUDE,
            "https://api.anthropic.com/v1", "claude-opus-5-5"),
    OPENAI("openai", "OpenAI", Wire.OPENAI,
            "https://api.openai.com/v1", "gpt-5-mini"),
    OPENROUTER("openrouter", "OpenRouter", Wire.OPENAI,
            "https://openrouter.ai/api/v1", "openrouter/auto"),
    GROQ("groq", "Groq", Wire.OPENAI,
            "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    /** Any service that speaks OpenAI's chat completions, at an address the person gives. */
    CUSTOM("custom", null, Wire.OPENAI, "", "");

    public enum Wire {
        GEMINI, CLAUDE, OPENAI
    }

    public final String id;
    /** Null for {@link #CUSTOM}, which is named from the app's strings. */
    @Nullable public final String displayName;
    public final Wire wire;
    public final String defaultBaseUrl;
    public final String defaultModel;

    AiService(String id, @Nullable String displayName, Wire wire, String defaultBaseUrl, String defaultModel) {
        this.id = id;
        this.displayName = displayName;
        this.wire = wire;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
    }

    @Nullable
    public static AiService fromId(@Nullable String id) {
        for (AiService service : values()) {
            if (service.id.equals(id)) {
                return service;
            }
        }
        return null;
    }

    /**
     * The service a key belongs to, from the prefix each service gives its keys; null when the
     * prefix is nobody's (then the service has to be picked in Settings).
     */
    @Nullable
    public static AiService detect(@Nullable String key) {
        if (key == null) {
            return null;
        }
        String k = key.trim();
        if (k.startsWith("sk-ant-")) {
            return CLAUDE;
        }
        if (k.startsWith("AIza")) {
            return GEMINI;
        }
        if (k.startsWith("sk-or-")) {
            return OPENROUTER;
        }
        if (k.startsWith("gsk_")) {
            return GROQ;
        }
        if (k.startsWith("sk-")) {
            return OPENAI;
        }
        return null;
    }
}
