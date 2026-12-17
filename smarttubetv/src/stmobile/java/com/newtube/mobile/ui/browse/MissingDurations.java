package com.newtube.mobile.ui.browse;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Times for cards YouTube sent without one (Trello "Video time doesnt always show").
 *
 * <p>Home's first row on the TV feed, "Previews for you" (tiles styled
 * {@code TILE_STYLE_YTLR_CAROUSEL}), carries no length and no watch percent: its one thumbnail
 * overlay is {@code progressOverlayViewModel}, the bar of the inline preview, whose
 * {@code durationMs} is the 40 s preview's. Measured on a Galaxy S23, signed in: 6 such cards, 5 of
 * them also in another Home row with their time.</p>
 *
 * <p>So, per feed: a card without a time takes it from the same video elsewhere in the list; a
 * video with no time anywhere is looked up once ({@link DurationLookup}), a few at a time. Times
 * found are kept while the screen lives, so a later page or a reload fills at once.</p>
 */
final class MissingDurations {
    /** At most this many lookups start per pass; the rest wait for the next update. */
    static final int MAX_LOOKUPS_PER_PASS = 4;
    private static final Pattern TIME = Pattern.compile("^\\d{1,2}(:\\d{2}){1,2}$");

    interface Lookup {
        /** Finds {@code videoId}'s time text ("12:34"); calls back with null when there is none. */
        void find(@NonNull String videoId, @NonNull Found found);
    }

    interface Found {
        void onFound(@Nullable String time);
    }

    private final Lookup mLookup;
    private final Map<String, String> mKnown = new HashMap<>();
    private final Set<String> mAsked = new HashSet<>();

    MissingDurations(@NonNull Lookup lookup) {
        mLookup = lookup;
    }

    /**
     * Learns the times {@code videos} show, gives them to the cards in it that lack one, and looks
     * up the rest. Returns the cards it changed (already-bound cards need a rebind). {@code onLater}
     * gets the cards a lookup fills afterwards.
     */
    @NonNull
    List<Video> fill(@NonNull List<Video> videos, @NonNull LaterFill onLater) {
        for (Video video : videos) {
            if (video != null && video.videoId != null && isTime(video.badge)) {
                mKnown.put(video.videoId, video.badge);
            }
        }
        List<Video> changed = new ArrayList<>();
        int started = 0;
        for (Video video : videos) {
            if (!needsTime(video)) {
                continue;
            }
            String time = mKnown.get(video.videoId);
            if (time != null) {
                video.badge = time;
                changed.add(video);
            } else if (started < MAX_LOOKUPS_PER_PASS && mAsked.add(video.videoId)) {
                started++;
                String videoId = video.videoId;
                mLookup.find(videoId, found -> {
                    if (isTime(found)) {
                        mKnown.put(videoId, found);
                        onLater.onFilled(videoId, found);
                    }
                });
            }
        }
        return changed;
    }

    interface LaterFill {
        /** A lookup found {@code time} for {@code videoId}: apply it to the cards on screen. */
        void onFilled(@NonNull String videoId, @NonNull String time);
    }

    /** Gives {@code time} to the cards of {@code videoId} in {@code videos} that still lack one. */
    @NonNull
    static List<Video> apply(@NonNull List<Video> videos, @NonNull String videoId, @NonNull String time) {
        List<Video> changed = new ArrayList<>();
        for (Video video : videos) {
            if (needsTime(video) && videoId.equals(video.videoId)) {
                video.badge = time;
                changed.add(video);
            }
        }
        return changed;
    }

    /** A plain video card with no time: not live, upcoming, a Short, a playlist, a channel or a download in progress. */
    static boolean needsTime(@Nullable Video video) {
        return video != null && video.videoId != null
                && (video.badge == null || video.badge.isEmpty())
                && !video.isLive && !video.isUpcoming && !video.isShorts && !video.hasNewContent
                && !video.isPlaylistCard() && !video.isChapter && !video.isPendingDownload() && !video.isLocal();
    }

    static boolean isTime(@Nullable String text) {
        return text != null && TIME.matcher(text).matches();
    }
}
