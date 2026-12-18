package com.newtube.mobile.subgen;

import androidx.annotation.Nullable;

import java.util.Collection;

/**
 * When the captions sheet offers "Generate subtitles": the video has no captions at all, or it
 * has some but none (made by the creator or by YouTube's speech recognition - translations don't
 * count) in the language spoken, and that language is one generated subtitles can do.
 *
 * <p>The spoken language is YouTube's tag on the original audio track; untagged videos fall back
 * to the title's script (Hebrew letters mean Hebrew). Pure logic, so it is unit-tested.
 */
public final class SubgenOffer {
    private SubgenOffer() {
    }

    /** The language the video is most likely spoken in, or null when nothing says. */
    @Nullable
    public static String spokenLanguage(@Nullable String audioTrackLanguage, @Nullable String title) {
        String tagged = SttCatalog.normalizeLanguage(audioTrackLanguage);
        if (tagged != null) {
            return tagged;
        }
        if (title != null && containsHebrew(title)) {
            return "he";
        }
        return null;
    }

    /**
     * @param captionLanguages language codes of the video's own caption tracks (not translations)
     */
    public static boolean shouldOffer(boolean engineSupported, @Nullable String spokenLanguage,
                                      Collection<String> captionLanguages, boolean isLive) {
        if (!engineSupported || isLive) {
            return false;
        }
        if (captionLanguages.isEmpty()) {
            return true;
        }
        if (spokenLanguage == null || SttCatalog.forLanguage(spokenLanguage) == null) {
            return false;
        }
        for (String language : captionLanguages) {
            if (spokenLanguage.equals(SttCatalog.normalizeLanguage(language))) {
                return false;
            }
        }
        return true;
    }

    /** The language the dialog starts on: spoken, else the phone's, else English. */
    public static String defaultLanguage(@Nullable String spokenLanguage, @Nullable String deviceLanguage) {
        if (SttCatalog.forLanguage(spokenLanguage) != null) {
            return SttCatalog.normalizeLanguage(spokenLanguage);
        }
        if (SttCatalog.forLanguage(deviceLanguage) != null) {
            return SttCatalog.normalizeLanguage(deviceLanguage);
        }
        return "en";
    }

    /** Seconds the job is likely to take: download, plus audio length over the model's speed. */
    public static long estimateSeconds(long videoSeconds, SttCatalog.Model model, long missingBytes) {
        long transcribe = (long) Math.ceil(videoSeconds / (double) model.speedFactor);
        long download = missingBytes / (2L * 1024 * 1024); // ~2 MB/s, a cautious mobile figure
        long audio = videoSeconds / 60; // ~360 KB a minute of 48 kbit/s audio
        return Math.max(10, transcribe + download + audio);
    }

    static boolean containsHebrew(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u05D0' && c <= '\u05EA') {
                return true;
            }
        }
        return false;
    }
}
