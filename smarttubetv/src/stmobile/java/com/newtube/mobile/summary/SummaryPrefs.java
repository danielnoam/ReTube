package com.newtube.mobile.summary;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * Settings › AI summary. The API key sits in a file of its own ({@link #KEY_FILE}) that every
 * backup leaves out - Android's (res/xml backup rules) and the app's own Backup &amp; restore
 * (BackupExclusions) - like the sign-in tokens: it is the person's key to a paid service.
 */
public final class SummaryPrefs {
    static final String FILE = "retube_ai_summary";
    /** Excluded from backups by name: keep in step with BackupExclusions and the backup rules. */
    static final String KEY_FILE = "retube_ai_key";

    private static final String ENABLED = "enabled";
    private static final String SERVICE = "service";
    private static final String MODEL = "model";
    private static final String BASE_URL = "base_url";
    private static final String LANGUAGE = "language";
    private static final String API_KEY = "api_key";

    /** {@link #getServiceId()} when the service follows the key. */
    public static final String SERVICE_AUTO = "auto";
    /** {@link #getLanguage} when summaries follow the app's language. */
    public static final String LANGUAGE_APP = "";

    private SummaryPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static SharedPreferences keyPrefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(KEY_FILE, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply();
    }

    public static String getApiKey(Context context) {
        return keyPrefs(context).getString(API_KEY, "");
    }

    public static void setApiKey(Context context, @Nullable String key) {
        String trimmed = key != null ? key.trim() : "";
        keyPrefs(context).edit().putString(API_KEY, trimmed).apply();
    }

    public static String getServiceId(Context context) {
        return prefs(context).getString(SERVICE, SERVICE_AUTO);
    }

    public static void setServiceId(Context context, String id) {
        prefs(context).edit().putString(SERVICE, id).apply();
    }

    /** The service in use: the one picked, else the one the key belongs to; null when neither. */
    @Nullable
    public static AiService getService(Context context) {
        AiService picked = AiService.fromId(getServiceId(context));
        return picked != null ? picked : AiService.detect(getApiKey(context));
    }

    /** The model set in Settings; empty for the service's default. */
    public static String getModelSetting(Context context) {
        return prefs(context).getString(MODEL, "");
    }

    public static void setModel(Context context, @Nullable String model) {
        prefs(context).edit().putString(MODEL, model != null ? model.trim() : "").apply();
    }

    public static String getModel(Context context, AiService service) {
        String model = getModelSetting(context);
        return !model.isEmpty() ? model : service.defaultModel;
    }

    /** The custom service's address; empty when unset. */
    public static String getBaseUrlSetting(Context context) {
        return prefs(context).getString(BASE_URL, "");
    }

    public static void setBaseUrl(Context context, @Nullable String url) {
        prefs(context).edit().putString(BASE_URL, url != null ? url.trim() : "").apply();
    }

    public static String getBaseUrl(Context context, AiService service) {
        return service == AiService.CUSTOM ? getBaseUrlSetting(context) : service.defaultBaseUrl;
    }

    /** A language tag ("he", "pt-BR"), or {@link #LANGUAGE_APP}. */
    public static String getLanguage(Context context) {
        return prefs(context).getString(LANGUAGE, LANGUAGE_APP);
    }

    public static void setLanguage(Context context, String tag) {
        prefs(context).edit().putString(LANGUAGE, tag).apply();
    }
}
