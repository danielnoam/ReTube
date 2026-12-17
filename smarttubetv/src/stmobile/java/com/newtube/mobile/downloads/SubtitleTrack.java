package com.newtube.mobile.downloads;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One caption track of a video as the downloader sees it: who made it (the creator, YouTube's
 * speech recognition, or a machine translation) and the timedtext link that fetches it as WebVTT.
 */
public final class SubtitleTrack {
    public static final int KIND_MANUAL = 0;
    public static final int KIND_AUTO = 1;
    public static final int KIND_TRANSLATED = 2;

    public final String language;
    @Nullable public final String name;
    public final int kind;
    public final boolean translatable;
    public final String url;

    SubtitleTrack(String language, @Nullable String name, int kind, boolean translatable, String url) {
        this.language = language;
        this.name = name;
        this.kind = kind;
        this.translatable = translatable;
        this.url = url;
    }

    /**
     * The tracks of a format info. Translations ride the origin track's link with a
     * {@code tlang} parameter; the per-dub transcripts of auto-dubbed videos are left out (their
     * timing follows the dub, not the original audio).
     */
    public static List<SubtitleTrack> from(@Nullable List<MediaSubtitle> subtitles) {
        List<SubtitleTrack> result = new ArrayList<>();
        if (subtitles == null) {
            return result;
        }
        for (MediaSubtitle subtitle : subtitles) {
            SubtitleTrack track = subtitle != null
                    ? of(subtitle.getLanguageCode(), subtitle.getName(), subtitle.getType(),
                    subtitle.isTranslatable(), subtitle.getBaseUrl())
                    : null;
            if (track != null) {
                result.add(track);
            }
        }
        return result;
    }

    @Nullable
    public static SubtitleTrack of(@Nullable String language, @Nullable String name, @Nullable String type,
                            boolean translatable, @Nullable String url) {
        if (language == null || language.isEmpty() || url == null || url.contains("variant=timing-optimized")) {
            return null;
        }
        int kind = url.contains("&tlang=") ? KIND_TRANSLATED : "asr".equals(type) ? KIND_AUTO : KIND_MANUAL;
        if (name != null && name.endsWith("*")) {
            name = name.substring(0, name.length() - 1).trim();
        }
        return new SubtitleTrack(language, name, kind, translatable, vtt(url));
    }

    /** The same track machine-translated into {@code language}. */
    SubtitleTrack translatedTo(String language) {
        String base = url.replaceAll("&tlang=[^&]*", "");
        return new SubtitleTrack(language, null, KIND_TRANSLATED, false, base + "&tlang=" + language);
    }

    /** "en", "en.auto" or "en.translated": the tag between the title and ".srt". */
    public String fileTag() {
        String tag = language.replaceAll("[^A-Za-z0-9-]", "");
        return kind == KIND_AUTO ? tag + ".auto" : kind == KIND_TRANSLATED ? tag + ".translated" : tag;
    }

    /** Asks timedtext for WebVTT whatever format the player's link carries. */
    static String vtt(String url) {
        if (url.matches(".*[?&]fmt=[^&]*.*")) {
            return url.replaceAll("([?&])fmt=[^&]*", "$1fmt=vtt");
        }
        return url + (url.contains("?") ? "&" : "?") + "fmt=vtt";
    }

    /** "en-GB" -> "en". */
    public static String primary(@Nullable String language) {
        if (language == null) {
            return "";
        }
        int dash = language.indexOf('-');
        if (dash < 0) {
            dash = language.indexOf('_');
        }
        return (dash > 0 ? language.substring(0, dash) : language).toLowerCase(Locale.ROOT);
    }
}
