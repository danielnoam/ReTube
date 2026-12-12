package com.newtube.mobile.downloads;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which caption tracks a download saves, written as a short spec so a download that outlives the
 * process (or a Retry) picks the same tracks again from a fresh format info:
 * <ul>
 *     <li>{@code lang:en+auto+translate}: the creator's English track; failing that, the
 *     auto-generated one ({@code +auto}); failing that, a machine translation ({@code +translate});</li>
 *     <li>{@code all+auto}: every creator track, one per language; with none, the auto-generated one;</li>
 *     <li>{@code track:1:en}: exactly that track (kind and language), picked on the download sheet;</li>
 *     <li>null or empty: no subtitles.</li>
 * </ul>
 * Pure Java so the rules are unit-tested.
 */
final class SubtitlePicker {
    static final String ALL = "all";
    private static final String LANG = "lang:";
    private static final String TRACK = "track:";
    private static final String AUTO = "+auto";
    private static final String TRANSLATE = "+translate";

    private SubtitlePicker() {
    }

    static String language(String language, boolean auto, boolean translate) {
        return LANG + language + (auto ? AUTO : "") + (translate ? TRANSLATE : "");
    }

    static String all(boolean auto) {
        return ALL + (auto ? AUTO : "");
    }

    static String track(SubtitleTrack track) {
        return TRACK + track.kind + ":" + track.language;
    }

    static List<SubtitleTrack> pick(@Nullable List<SubtitleTrack> tracks, @Nullable String spec) {
        List<SubtitleTrack> result = new ArrayList<>();
        if (tracks == null || tracks.isEmpty() || spec == null || spec.isEmpty()) {
            return result;
        }
        boolean auto = spec.contains(AUTO);
        boolean translate = spec.contains(TRANSLATE);
        String body = spec.replace(AUTO, "").replace(TRANSLATE, "");

        if (body.equals(ALL)) {
            Set<String> languages = new HashSet<>();
            for (SubtitleTrack track : tracks) {
                if (track.kind == SubtitleTrack.KIND_MANUAL && languages.add(track.language)) {
                    result.add(track);
                }
            }
            if (result.isEmpty() && auto) {
                SubtitleTrack original = first(tracks, SubtitleTrack.KIND_AUTO, null);
                if (original != null) {
                    result.add(original);
                }
            }
        } else if (body.startsWith(TRACK)) {
            String[] parts = body.substring(TRACK.length()).split(":", 2);
            if (parts.length == 2) {
                try {
                    SubtitleTrack track = exact(tracks, Integer.parseInt(parts[0]), parts[1]);
                    if (track != null) {
                        result.add(track);
                    }
                } catch (NumberFormatException ignored) {
                    // a hand-edited spec: nothing to save
                }
            }
        } else if (body.startsWith(LANG)) {
            SubtitleTrack track = forLanguage(tracks, body.substring(LANG.length()), auto, translate);
            if (track != null) {
                result.add(track);
            }
        }
        return result;
    }

    @Nullable
    private static SubtitleTrack forLanguage(List<SubtitleTrack> tracks, String language, boolean auto, boolean translate) {
        if (language.isEmpty()) {
            return null;
        }
        SubtitleTrack track = first(tracks, SubtitleTrack.KIND_MANUAL, language);
        if (track == null && auto) {
            track = first(tracks, SubtitleTrack.KIND_AUTO, language);
        }
        if (track == null && translate) {
            track = first(tracks, SubtitleTrack.KIND_TRANSLATED, language);
            if (track == null) {
                SubtitleTrack origin = translatable(tracks, SubtitleTrack.KIND_MANUAL);
                if (origin == null) {
                    origin = translatable(tracks, SubtitleTrack.KIND_AUTO);
                }
                track = origin != null ? origin.translatedTo(language) : null;
            }
        }
        return track;
    }

    /** The first track of a kind in {@code language} (exact tag first, then the same base language). */
    @Nullable
    private static SubtitleTrack first(List<SubtitleTrack> tracks, int kind, @Nullable String language) {
        if (language == null) {
            for (SubtitleTrack track : tracks) {
                if (track.kind == kind) {
                    return track;
                }
            }
            return null;
        }
        SubtitleTrack exact = exact(tracks, kind, language);
        if (exact != null) {
            return exact;
        }
        String primary = SubtitleTrack.primary(language);
        for (SubtitleTrack track : tracks) {
            if (track.kind == kind && SubtitleTrack.primary(track.language).equals(primary)) {
                return track;
            }
        }
        return null;
    }

    @Nullable
    private static SubtitleTrack exact(List<SubtitleTrack> tracks, int kind, String language) {
        for (SubtitleTrack track : tracks) {
            if (track.kind == kind && track.language.equalsIgnoreCase(language)) {
                return track;
            }
        }
        return null;
    }

    @Nullable
    private static SubtitleTrack translatable(List<SubtitleTrack> tracks, int kind) {
        for (SubtitleTrack track : tracks) {
            if (track.kind == kind && track.translatable) {
                return track;
            }
        }
        return null;
    }
}
