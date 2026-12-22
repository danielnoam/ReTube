package com.newtube.mobile.player;

import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.ExoFormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorManager;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorUtil;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.track.MediaTrack;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.track.SubtitleTrack;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.youtubeapi.videoinfo.models.TranslatedCaptionTrack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Media3 replacement for {@code TrackSelectorManager}: translates the app's
 * {@link FormatItem} vocabulary (persisted presets, explicit picks, the quality sheet) into media3
 * {@code DefaultTrackSelector} parameters, and the current {@link Tracks} back into
 * {@link FormatItem} lists for the pickers.
 *
 * <p>Auto maps to ceiling constraints under which the player's own adaptive selection adapts.
 * A saved resolution preset or explicit stream maps to a {@link TrackSelectionOverride}.
 * Overrides bind to a concrete {@code TrackGroup} of the CURRENT
 * source, so explicit picks are re-resolved on every tracks change; the shared
 * {@code VideoStateController.restoreFormats} keeps calling {@code setFormat} on each new video,
 * exactly like on the legacy path.</p>
 */
class Media3TrackAdapter {

    private static final String TAG = Media3TrackAdapter.class.getSimpleName();

    /** Marks YouTube's untranslated audio variant in the generated MPD's language label. */
    private static final String ORIGINAL_AUDIO_MARK = "original";

    private final DefaultTrackSelector mTrackSelector;
    /** What the app asked for, per renderer index. Never the momentary ABR rung. */
    private final FormatItem[] mTargets = new FormatItem[3];
    private Tracks mTracks = Tracks.EMPTY;
    /** NEWTUBE(mobile): default multi-audio videos to the untranslated ("original") track. */
    private boolean mPreferOriginalAudio;

    Media3TrackAdapter(DefaultTrackSelector trackSelector) {
        mTrackSelector = trackSelector;
    }

    void setPreferOriginalAudio(boolean prefer) {
        mPreferOriginalAudio = prefer;
    }

    /** New source opened: stale (group-bound) overrides can't apply to the next video. */
    void onSourceChanged() {
        mTracks = Tracks.EMPTY;
        mTrackSelector.setParameters(mTrackSelector.buildUponParameters()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT));
    }

    /**
     * NEWTUBE(bg-audio): drop the whole video renderer for true background audio-only playback
     * (no PiP, no in-app mini-player) so VIDEO stops both downloading and decoding; re-enable on
     * foreground return. Single owner for the flag: composes with the CURRENT parameters (never a
     * snapshot), so the quality/audio/subtitle writes elsewhere neither clear it nor are cleared by
     * it, and {@link #onSourceChanged} only drops group-bound overrides - so the flag survives an
     * autoplay-advance on the reused selector.
     */
    void setVideoTrackDisabled(boolean disabled) {
        mTrackSelector.setParameters(mTrackSelector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled));
    }

    /** Fresh tracks from the player: re-resolve every explicit target against the new groups. */
    void onTracksChanged(Tracks tracks) {
        mTracks = tracks;

        for (FormatItem target : mTargets) {
            if (target != null) {
                applyTarget(target);
            }
        }

        // No explicit audio pick anywhere: steer media3's default to the untranslated track
        // (YouTube auto-dubs put the dubbed language first otherwise).
        if (mPreferOriginalAudio && mTargets[FormatItem.TYPE_AUDIO] == null) {
            applyOriginalAudioDefault();
        }
    }

    void selectFormat(FormatItem formatItem) {
        if (formatItem == null) {
            return;
        }

        int type = formatItem.getType();
        if (type < 0 || type >= mTargets.length) {
            return;
        }

        mTargets[type] = formatItem;
        NetPath.log(NetPath.context() + " track-request type=" + type + " target=" + formatItem
                + " auto=" + isAutoTarget(formatItem));
        applyTarget(formatItem);
    }

    @Nullable
    FormatItem getSelectedFormat(int rendererIndex) {
        FormatItem target = rendererIndex >= 0 && rendererIndex < mTargets.length ? mTargets[rendererIndex] : null;
        if (target != null) {
            return target;
        }

        // Fall back to what is actually playing.
        for (Tracks.Group group : mTracks.getGroups()) {
            if (Media3FormatConverter.rendererIndexForTrackType(group.getType()) != rendererIndex) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSelected(i)) {
                    return toFormatItem(rendererIndex, group, i, true);
                }
            }
        }

        return null;
    }

    List<FormatItem> getFormats(int rendererIndex) {
        List<FormatItem> result = new ArrayList<>();

        for (Tracks.Group group : mTracks.getGroups()) {
            if (Media3FormatConverter.rendererIndexForTrackType(group.getType()) != rendererIndex) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) {
                    continue;
                }
                result.add(toFormatItem(rendererIndex, group, i, group.isTrackSelected(i)));
            }
        }

        if (rendererIndex == TrackSelectorManager.RENDERER_INDEX_VIDEO) {
            // The pickers expect quality-descending order ("first of each rung is its best variant").
            // Rungs by class, not height: a vertical video's 608x1080 is a 480p stream.
            Collections.sort(result, (item1, item2) -> {
                int rung1 = VideoRung.classHeight(item1.getWidth(), item1.getHeight());
                int rung2 = VideoRung.classHeight(item2.getWidth(), item2.getHeight());
                if (rung2 != rung1) {
                    return rung2 - rung1;
                }
                if (item2.getFrameRate() != item1.getFrameRate()) {
                    return Float.compare(item2.getFrameRate(), item1.getFrameRate());
                }
                MediaTrack track1 = item1.getTrack();
                MediaTrack track2 = item2.getTrack();
                int codec = MediaTrack.getCodecWeight(track2) - MediaTrack.getCodecWeight(track1);
                if (codec != 0) {
                    return codec;
                }
                int bitrate1 = track1 != null && track1.format != null ? track1.format.bitrate : -1;
                int bitrate2 = track2 != null && track2.format != null ? track2.format.bitrate : -1;
                return bitrate2 - bitrate1;
            });
        }

        return result;
    }

    // ---------------------------------------------------------------------------------
    // FormatItem -> selector parameters
    // ---------------------------------------------------------------------------------

    private void applyTarget(FormatItem item) {
        switch (item.getType()) {
            case FormatItem.TYPE_VIDEO:
                applyVideoTarget(item);
                break;
            case FormatItem.TYPE_AUDIO:
                applyAudioTarget(item);
                break;
            case FormatItem.TYPE_SUBTITLE:
                applySubtitleTarget(item);
                break;
        }
    }

    /**
     * The legacy default has no id and isPreset=false. Explicit video settings have
     * isPreset=true: keep those fixed, even though they have no source-specific id yet.
     */
    private static boolean isAutoTarget(FormatItem item) {
        if (item.isPreset()) {
            return item.getType() != FormatItem.TYPE_VIDEO;
        }
        MediaTrack track = item.getTrack();
        return track == null || track.format == null || track.format.id == null;
    }

    private void applyVideoTarget(FormatItem item) {
        DefaultTrackSelector.Parameters.Builder builder = mTrackSelector.buildUponParameters();

        if (isAutoTarget(item)) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO);
            // A square ceiling: the preset's class in either orientation (see VideoRung).
            int ceiling = VideoRung.ceilingSide(VideoRung.classHeight(item.getWidth(), item.getHeight()));
            builder.setMaxVideoSize(ceiling, ceiling);
            builder.setMaxVideoFrameRate(item.getFrameRate() > 0 ? Math.round(item.getFrameRate()) + 1 : Integer.MAX_VALUE);
            // Soft preference; media3 falls back to whatever the stream actually has.
            MediaTrack track = item.getTrack();
            String codec = track != null && track.format != null ? track.format.codecs : null;
            builder.setPreferredVideoMimeTypes(mimeTypesForCodec(codec));
        } else {
            TrackLocation location = item.isPreset() ? findBestVideoTrack(item)
                    : findTrack(TrackSelectorManager.RENDERER_INDEX_VIDEO, item);
            if (location == null && !item.isPreset()) {
                location = findBestVideoTrack(item);
            }
            if (location != null) {
                // Lift the Auto ceiling out of the way: the override itself pins the track.
                builder.setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE);
                builder.setMaxVideoFrameRate(Integer.MAX_VALUE);
                builder.setPreferredVideoMimeTypes();
                builder.setOverrideForType(
                        new TrackSelectionOverride(location.group.getMediaTrackGroup(), location.trackIndex));
            } else {
                // NEWTUBE(quality-pin): the rung doesn't exist on this video (a persisted pick
                // carried to a stream offering only other rungs). Cap ABR at the picked rung's
                // own size instead of leaving the lifted unbounded ceiling - the user's choice
                // must never be exceeded, only fallen under. (Tracks not known yet falls here
                // too; onTracksChanged re-resolves once they arrive.)
                builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO);
                if (item.getWidth() > 0 && item.getHeight() > 0) {
                    builder.setMaxVideoSize(item.getWidth(), item.getHeight());
                }
                Log.d(TAG, "applyVideoTarget: no track matches %s, capping ABR at its size", item);
            }
        }

        mTrackSelector.setParameters(builder);
    }

    /** Highest supported rung under the saved choice; codec preference must not lower resolution. */
    @Nullable
    private TrackLocation findBestVideoTrack(FormatItem target) {
        int ceiling = VideoRung.classHeight(target.getWidth(), target.getHeight());
        FormatItem best = null;
        // Already sorted by resolution, frame rate and codec quality.
        for (FormatItem candidate : getFormats(TrackSelectorManager.RENDERER_INDEX_VIDEO)) {
            int rung = VideoRung.classHeight(candidate.getWidth(), candidate.getHeight());
            if (rung <= 0 || rung > ceiling
                    || (target.getFrameRate() > 0 && target.getFrameRate() <= 40
                            && candidate.getFrameRate() > 40)) {
                continue;
            }
            if (best == null || (rung == VideoRung.classHeight(best.getWidth(), best.getHeight())
                    && codecFamilyEquals(codecOf(target), codecOf(candidate))
                    && !codecFamilyEquals(codecOf(target), codecOf(best)))) {
                best = candidate;
            }
        }
        return best != null ? findTrack(TrackSelectorManager.RENDERER_INDEX_VIDEO, best) : null;
    }

    private void applyAudioTarget(FormatItem item) {
        DefaultTrackSelector.Parameters.Builder builder = mTrackSelector.buildUponParameters();

        if (isAutoTarget(item)) {
            builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO);
            mTrackSelector.setParameters(builder);
            if (mPreferOriginalAudio) {
                applyOriginalAudioDefault();
            }
            return;
        }

        TrackLocation location = findTrack(TrackSelectorManager.RENDERER_INDEX_AUDIO, item);
        if (location != null) {
            builder.setOverrideForType(
                    new TrackSelectionOverride(location.group.getMediaTrackGroup(), location.trackIndex));
            mTrackSelector.setParameters(builder);
        } else {
            mTrackSelector.setParameters(builder);
            // The persisted variant doesn't exist on this video at all: fall back to the
            // untranslated track rather than whatever adaptation set the manifest lists first.
            if (mPreferOriginalAudio) {
                applyOriginalAudioDefault();
            }
        }
    }

    private void applySubtitleTarget(FormatItem item) {
        DefaultTrackSelector.Parameters.Builder builder = mTrackSelector.buildUponParameters();

        if (item.isDefault() || item.getLanguage() == null) {
            // The "None" entry.
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        } else {
            TrackLocation location = findTrack(TrackSelectorManager.RENDERER_INDEX_SUBTITLE, item);
            if (location != null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
                builder.setOverrideForType(
                        new TrackSelectionOverride(location.group.getMediaTrackGroup(), location.trackIndex));
            } else {
                // NEWTUBE(captions-language): this video has no track in the picked language (or
                // its tracks aren't known yet): captions off for it, the pick kept for the next
                // one. A preferred language here let media3 choose by its own rules (default
                // flag, the phone's caption locale) - a language the user never picked.
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT);
            }
        }

        mTrackSelector.setParameters(builder);
    }

    /** No pick at all: default the audio to YouTube's untranslated ("original") variant. */
    private void applyOriginalAudioDefault() {
        TrackLocation best = null;
        int bestBitrate = -1;
        boolean multipleLanguages = false;
        boolean seenAny = false;
        String firstLanguage = null;

        for (Tracks.Group group : mTracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) {
                    continue;
                }
                String language = Media3FormatConverter.pickLanguage(group.getTrackFormat(i));
                if (!seenAny) {
                    // A plain null-check can't track the first language: the original often has
                    // no xtags (language == null), and it must still count as a distinct variant.
                    seenAny = true;
                    firstLanguage = language;
                } else if (!TextUtils.equals(firstLanguage, language)) {
                    multipleLanguages = true;
                }
                if (isOriginalAudio(group.getTrackFormat(i))) {
                    int bitrate = group.getTrackFormat(i).bitrate;
                    if (bitrate > bestBitrate) {
                        bestBitrate = bitrate;
                        best = new TrackLocation(group, i);
                    }
                }
            }
        }

        // Single-language videos: media3's own default is already right; don't pin anything.
        if (best != null && multipleLanguages) {
            mTrackSelector.setParameters(mTrackSelector.buildUponParameters()
                    .setOverrideForType(
                            new TrackSelectionOverride(best.group.getMediaTrackGroup(), best.trackIndex)));
        }
    }

    /** Preset codec ("vp9"/"avc"...) -> soft media3 mime preference; unknown -> no preference. */
    private static String[] mimeTypesForCodec(@Nullable String codec) {
        if (codec == null) {
            return new String[0];
        }
        String lower = codec.toLowerCase();
        if (lower.contains("vp9") || lower.contains("vp09")) {
            return new String[]{androidx.media3.common.MimeTypes.VIDEO_VP9};
        }
        if (lower.contains("avc")) {
            return new String[]{androidx.media3.common.MimeTypes.VIDEO_H264};
        }
        if (lower.contains("av01")) {
            return new String[]{androidx.media3.common.MimeTypes.VIDEO_AV1};
        }
        return new String[0];
    }

    // ---------------------------------------------------------------------------------
    // Matching
    // ---------------------------------------------------------------------------------

    private static class TrackLocation {
        final Tracks.Group group;
        final int trackIndex;

        TrackLocation(Tracks.Group group, int trackIndex) {
            this.group = group;
            this.trackIndex = trackIndex;
        }
    }

    /**
     * Locates the media3 track a {@link FormatItem} means. Prefer format-id matches whose video
     * quality also matches: HLS can reuse one id across its rungs. Then fall back to rung + codec family
     * for video and language for subtitles. Audio itags are NOT unique on multi-language
     * videos (every dub carries its own "251"; a persisted "en-us (original)" 251 once pinned a
     * pt-br auto-dub on a Spanish video), so audio ranks by language first:
     * {@link #findAudioTrack}.
     */
    @Nullable
    private TrackLocation findTrack(int rendererIndex, FormatItem item) {
        if (rendererIndex == TrackSelectorManager.RENDERER_INDEX_AUDIO) {
            return findAudioTrack(item);
        }
        if (rendererIndex == TrackSelectorManager.RENDERER_INDEX_SUBTITLE) {
            return findSubtitleTrack(item);
        }
        String targetId = item.getFormatId();
        TrackLocation fallback = null;

        for (Tracks.Group group : mTracks.getGroups()) {
            if (Media3FormatConverter.rendererIndexForTrackType(group.getType()) != rendererIndex) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) {
                    continue;
                }
                androidx.media3.common.Format format = group.getTrackFormat(i);
                boolean compatible = matchesLoosely(rendererIndex, item, format);

                if (targetId != null && targetId.equals(format.id)
                        && (rendererIndex != TrackSelectorManager.RENDERER_INDEX_VIDEO || compatible)) {
                    return new TrackLocation(group, i);
                }

                if (fallback == null && compatible) {
                    fallback = new TrackLocation(group, i);
                }
            }
        }

        return fallback;
    }

    /**
     * NEWTUBE(audio-track): the track a stored audio pick means on the current video - the
     * language variant first, the itag last, because every variant repeats the same itags.
     * <ol>
     *   <li>the same variant and itag (exact);</li>
     *   <li>the same variant (identical label) in the same codec family, then in any codec (a
     *       Spanish Opus 251 pick plays Spanish AAC where the video has no Spanish Opus - not
     *       English 251);</li>
     *   <li>the same language (primary subtag: "en" = "en-US", never "en" = "ben") with
     *       another variant tag, same codec family first;</li>
     *   <li>otherwise the original: its track with the same itag, then the same codec family,
     *       then its best one (a stored untagged 251 plays an AAC-only original - not a dub's
     *       251);</li>
     *   <li>only on a video with no original marked, the same itag in any variant.</li>
     * </ol>
     * An item without a language (a single-language video's track, the sheet's "Default" row)
     * is its own variant: it matches untagged tracks only.
     */
    @Nullable
    private TrackLocation findAudioTrack(FormatItem item) {
        String targetId = item.getFormatId();
        String language = item.getLanguage();
        String codec = codecOf(item);

        TrackLocation exactSameCodec = null;
        TrackLocation exactBest = null;
        int exactBitrate = Integer.MIN_VALUE;
        TrackLocation sameLanguageSameCodec = null;
        TrackLocation sameLanguage = null;
        int sameLanguageBitrate = Integer.MIN_VALUE;
        TrackLocation originalSameId = null;
        TrackLocation originalSameCodec = null;
        TrackLocation originalBest = null;
        int originalBestBitrate = Integer.MIN_VALUE;
        TrackLocation sameId = null;

        for (Tracks.Group group : mTracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) {
                    continue;
                }
                androidx.media3.common.Format format = group.getTrackFormat(i);
                boolean idEquals = targetId != null && targetId.equals(format.id);
                String trackLanguage = Media3FormatConverter.pickLanguage(format);

                if (sameVariant(language, trackLanguage)) {
                    if (idEquals) {
                        return new TrackLocation(group, i);
                    }
                    if (exactSameCodec == null && codecFamilyEquals(codec, format.codecs)) {
                        exactSameCodec = new TrackLocation(group, i);
                    }
                    if (format.bitrate > exactBitrate) {
                        exactBitrate = format.bitrate;
                        exactBest = new TrackLocation(group, i);
                    }
                    continue;
                }

                if (audioLanguageEquals(language, trackLanguage)) {
                    if (sameLanguageSameCodec == null && codecFamilyEquals(codec, format.codecs)) {
                        sameLanguageSameCodec = new TrackLocation(group, i);
                    }
                    if (format.bitrate > sameLanguageBitrate) {
                        sameLanguageBitrate = format.bitrate;
                        sameLanguage = new TrackLocation(group, i);
                    }
                    continue;
                }

                if (isOriginalAudio(format)) {
                    if (idEquals && originalSameId == null) {
                        originalSameId = new TrackLocation(group, i);
                    }
                    if (originalSameCodec == null && codecFamilyEquals(codec, format.codecs)) {
                        originalSameCodec = new TrackLocation(group, i);
                    }
                    if (format.bitrate > originalBestBitrate) {
                        originalBestBitrate = format.bitrate;
                        originalBest = new TrackLocation(group, i);
                    }
                }
                if (idEquals && sameId == null) {
                    sameId = new TrackLocation(group, i);
                }
            }
        }

        TrackLocation[] ranked = {exactSameCodec, exactBest, sameLanguageSameCodec, sameLanguage,
                originalSameId, originalSameCodec, originalBest, sameId};
        for (TrackLocation location : ranked) {
            if (location != null) {
                return location;
            }
        }
        return null;
    }

    /**
     * NEWTUBE(captions-language): the track a stored caption pick means on the current video.
     * Caption ids can't identify it: the generated MPD numbers its adaptation sets in order, so the
     * previous video's "5" is any language here (that turned captions on in a random language).
     * By name, with the id only a tiebreak between tracks of the same name:
     * <ol>
     *   <li>the video's own (human) track with the same name, then one in the same language
     *       ("English (United Kingdom)" for "English") - preferred even for an auto-generated
     *       pick;</li>
     *   <li>the auto track with the same name ("English (auto-generated)*", or the same
     *       translation "Spanish*");</li>
     *   <li>the auto-generated track in the same language;</li>
     *   <li>only for a translation pick, a translation into the same language.</li>
     * </ol>
     * Nothing else: no match leaves captions off for this video. A machine translation is never
     * turned on for a pick of a video's own track.
     */
    @Nullable
    private TrackLocation findSubtitleTrack(FormatItem item) {
        String language = item.getLanguage();
        if (language == null) {
            return null;
        }
        String targetId = item.getFormatId();
        boolean pickedTranslation = isCaptionTranslation(language);

        TrackLocation humanSameName = null;
        TrackLocation humanSameLanguage = null;
        TrackLocation autoSameName = null;
        TrackLocation autoGeneratedSameLanguage = null;
        TrackLocation translationSameLanguage = null;

        for (Tracks.Group group : mTracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) {
                    continue;
                }
                androidx.media3.common.Format format = group.getTrackFormat(i);
                String name = Media3FormatConverter.pickLanguage(format);
                if (name == null) {
                    continue;
                }
                boolean sameName = language.equalsIgnoreCase(name);
                boolean sameLanguage = sameName || captionLanguageEquals(language, format);

                if (!sameLanguage) {
                    continue;
                }
                TrackLocation location = new TrackLocation(group, i);
                if (!SubtitleTrack.isAuto(name)) {
                    if (sameName && targetId != null && targetId.equals(format.id)) {
                        return location;
                    }
                    if (sameName && humanSameName == null) {
                        humanSameName = location;
                    }
                    if (humanSameLanguage == null) {
                        humanSameLanguage = location;
                    }
                } else if (sameName) {
                    if (autoSameName == null || (targetId != null && targetId.equals(format.id))) {
                        autoSameName = location;
                    }
                } else if (!isCaptionTranslation(name)) {
                    if (autoGeneratedSameLanguage == null) {
                        autoGeneratedSameLanguage = location;
                    }
                } else if (pickedTranslation && translationSameLanguage == null) {
                    translationSameLanguage = location;
                }
            }
        }

        TrackLocation[] ranked = {humanSameName, humanSameLanguage, autoSameName,
                autoGeneratedSameLanguage, translationSameLanguage};
        for (TrackLocation location : ranked) {
            if (location != null) {
                return location;
            }
        }
        return null;
    }

    /**
     * Caption names in one language: the same base name ("English (auto-generated)*" and
     * "English (United Kingdom)" are both "english"), or - for a pick stored as a bare code
     * (casting, remote control) - the same primary language code. Never a substring: "en" isn't
     * inside "French".
     */
    private static boolean captionLanguageEquals(String language, androidx.media3.common.Format format) {
        String base = captionBaseName(language);
        if (!base.isEmpty() && base.equals(captionBaseName(Media3FormatConverter.pickLanguage(format)))) {
            return true;
        }
        return isLanguageCode(language) && isLanguageCode(format.language)
                && audioLanguageEquals(language, format.language);
    }

    /** "English (auto-generated)*" -> "english": no auto marker, no " (...)" or " - ..." suffix. */
    static String captionBaseName(@Nullable String name) {
        if (name == null) {
            return "";
        }
        String base = name.trim();
        if (base.endsWith(TranslatedCaptionTrack.TRANSLATE_MARKER)) {
            base = base.substring(0, base.length() - TranslatedCaptionTrack.TRANSLATE_MARKER.length());
        }
        int cut = base.indexOf(" (");
        if (cut > 0) {
            base = base.substring(0, cut);
        }
        cut = base.indexOf(" - ");
        if (cut > 0) {
            base = base.substring(0, cut);
        }
        return base.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * YouTube's machine translation of a video's track: marked like an auto-generated one, but
     * named after the language alone ("Spanish*"), where an auto-generated track always says so
     * in parentheses ("English (auto-generated)*").
     */
    static boolean isCaptionTranslation(@Nullable String name) {
        return SubtitleTrack.isAuto(name) && !name.contains(" (");
    }

    /** "en", "pt-BR", "zh-Hans": a language code rather than a display name. */
    private static boolean isLanguageCode(@Nullable String language) {
        return language != null && language.matches("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})*");
    }

    /** The untranslated variant: Role=main in our generated MPDs, "(original)" in the label. */
    private static boolean isOriginalAudio(androidx.media3.common.Format format) {
        return (format.roleFlags & C.ROLE_FLAG_MAIN) != 0
                || containsIgnoreCase(Media3FormatConverter.pickLanguage(format), ORIGINAL_AUDIO_MARK);
    }

    private static boolean matchesLoosely(int rendererIndex, FormatItem item, androidx.media3.common.Format format) {
        switch (rendererIndex) {
            case TrackSelectorManager.RENDERER_INDEX_VIDEO:
                // Same class, not same height: a 1080p pick carried from a landscape video to a
                // vertical one means 1080x1920, not the 608x1080 (480p) that shares its height.
                // A pick stored without its width can only be matched by height, as before.
                return (item.getWidth() > 0
                                ? VideoRung.classHeight(item.getWidth(), item.getHeight())
                                        == VideoRung.classHeight(format.width, format.height)
                                : item.getHeight() == format.height)
                        // Match the phone's standard/high-fps choices; 25 -> 30 fps on a new
                        // video keeps the same choice, and unknown metadata cannot rule it out.
                        && (item.getFrameRate() <= 0 || format.frameRate <= 0
                                || (item.getFrameRate() > 40) == (format.frameRate > 40))
                        && (codecOf(item) == null || format.codecs == null
                                || codecFamilyEquals(codecOf(item), format.codecs));
            case TrackSelectorManager.RENDERER_INDEX_AUDIO:
                return audioLanguageEquals(item.getLanguage(), Media3FormatConverter.pickLanguage(format))
                        && codecFamilyEquals(codecOf(item), format.codecs);
            default:
                return false;
        }
    }

    @Nullable
    private static String codecOf(FormatItem item) {
        MediaTrack track = item.getTrack();
        return track != null && track.format != null ? track.format.codecs : null;
    }

    private static boolean codecFamilyEquals(@Nullable String codecs1, @Nullable String codecs2) {
        if (codecs1 == null || codecs2 == null) {
            return codecs1 == null && codecs2 == null;
        }
        return Helpers.equals(TrackSelectorUtil.codecNameShort(codecs1), TrackSelectorUtil.codecNameShort(codecs2));
    }

    /** The same audio variant: the identical label ("es (dubbed)"), or both untagged. */
    private static boolean sameVariant(@Nullable String language1, @Nullable String language2) {
        if (language1 == null || language2 == null) {
            return language1 == null && language2 == null;
        }
        return language1.equalsIgnoreCase(language2);
    }

    /**
     * NEWTUBE(issues #52/#53): audio languages are equal when their primary language subtags are
     * ("en" = "en-US" = "en (original)", "es" = "es-419"; never "en" = "ben").
     * The old substring test matched "en" inside "ben (dubbed)" or "de" inside "(dubbed)".
     */
    static boolean audioLanguageEquals(@Nullable String language1, @Nullable String language2) {
        if (language1 == null || language2 == null) {
            return language1 == null && language2 == null;
        }
        String primary1 = primaryLanguage(language1);
        return !primary1.isEmpty() && primary1.equals(primaryLanguage(language2));
    }

    /** "en-US (original)" -> "en": the leading letters, lower-cased. */
    static String primaryLanguage(String language) {
        int end = 0;
        String trimmed = language.trim();
        while (end < trimmed.length() && Character.isLetter(trimmed.charAt(end))) {
            end++;
        }
        return trimmed.substring(0, end).toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean containsIgnoreCase(@Nullable String haystack, @Nullable String needle) {
        if (haystack == null || needle == null) {
            return false;
        }
        return haystack.toLowerCase().contains(needle.toLowerCase());
    }

    // ---------------------------------------------------------------------------------
    // media3 track -> FormatItem
    // ---------------------------------------------------------------------------------

    private static FormatItem toFormatItem(int rendererIndex, Tracks.Group group, int trackIndex, boolean selected) {
        MediaTrack mediaTrack = Media3FormatConverter.toMediaTrack(rendererIndex, group.getTrackFormat(trackIndex));
        if (mediaTrack != null) {
            mediaTrack.isSelected = selected;
        }
        return ExoFormatItem.from(mediaTrack);
    }
}
