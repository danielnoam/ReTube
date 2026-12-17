package com.newtube.mobile.ui.browse;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Details for cards YouTube sent without them (Trello "Video time doesnt always show").
 *
 * <p>Home's first row on the TV feed, "Previews for you" (tiles styled
 * {@code TILE_STYLE_YTLR_CAROUSEL}), carries a title and a thumbnail and nothing else: no length, no
 * watch percent, no channel, views or age. Its one thumbnail overlay is
 * {@code progressOverlayViewModel}, the bar of the inline preview, whose {@code durationMs} is the
 * 40 s preview's. Measured on a Galaxy S23, signed in: 6 such cards, 5 of them also in another Home
 * row with all their details.</p>
 *
 * <p>So, per feed: a card takes what it lacks (time, the "channel · views · age" line, channel name
 * and id) from the same video elsewhere in the list, never replacing what it has. A card still without
 * a time is looked up once ({@link DetailsLookup}), a few at a time; only a missing time starts a
 * lookup, so rows that just have no info line (some playlists) cost nothing. Details found are kept
 * while the screen lives, so a later page or a reload fills at once.</p>
 */
final class MissingDetails {
    /** At most this many lookups start per pass; the rest wait for the next update. */
    static final int MAX_LOOKUPS_PER_PASS = 4;
    private static final Pattern TIME = Pattern.compile("^\\d{1,2}(:\\d{2}){1,2}$");

    /** What a lookup found; any field may be missing. */
    static final class Details {
        @Nullable final String time;
        @Nullable final String author;
        @Nullable final String channelId;
        @Nullable final String views;
        @Nullable final String age;

        Details(@Nullable String time, @Nullable String author, @Nullable String channelId,
                @Nullable String views, @Nullable String age) {
            this.time = isTime(time) ? time : null;
            this.author = emptyToNull(author);
            this.channelId = emptyToNull(channelId);
            this.views = emptyToNull(views);
            this.age = emptyToNull(age);
        }

        boolean isEmpty() {
            return time == null && author == null && channelId == null && views == null && age == null;
        }

        /** "channel · views · age", formatted like every other card's line. */
        @Nullable
        CharSequence info() {
            return author == null && views == null && age == null ? null : YouTubeHelper.createInfo(author, views, age);
        }
    }

    interface Lookup {
        /** Finds {@code videoId}'s details; calls back with null when there are none. */
        void find(@NonNull String videoId, @NonNull Found found);
    }

    interface Found {
        void onFound(@Nullable Details details);
    }

    interface LaterFill {
        /** A lookup found {@code details} for {@code videoId}: apply them to the cards on screen. */
        void onFilled(@NonNull String videoId, @NonNull Details details);
    }

    /** The best known details of one video. */
    private static final class Known {
        @Nullable String time;
        @Nullable CharSequence info;
        @Nullable String author;
        @Nullable String channelId;
    }

    private final Lookup mLookup;
    private final Map<String, Known> mKnown = new HashMap<>();
    private final Set<String> mAsked = new HashSet<>();

    MissingDetails(@NonNull Lookup lookup) {
        mLookup = lookup;
    }

    /**
     * Learns the details {@code videos} show, gives them to the cards in it that lack them, and looks
     * up the cards still without a time. Returns the cards it changed (already-bound cards need a
     * rebind). {@code onLater} gets what a lookup finds afterwards.
     */
    @NonNull
    List<Video> fill(@NonNull List<Video> videos, @NonNull LaterFill onLater) {
        for (Video video : videos) {
            if (video != null && video.videoId != null) {
                learn(video);
            }
        }
        List<Video> changed = new ArrayList<>();
        int started = 0;
        for (Video video : videos) {
            if (!needsDetails(video)) {
                continue;
            }
            Known known = mKnown.get(video.videoId);
            if (known != null && apply(video, known)) {
                changed.add(video);
            }
            if (missesTime(video) && started < MAX_LOOKUPS_PER_PASS && mAsked.add(video.videoId)) {
                started++;
                String videoId = video.videoId;
                mLookup.find(videoId, details -> {
                    if (details != null && !details.isEmpty()) {
                        merge(known(videoId), details);
                        onLater.onFilled(videoId, details);
                    }
                });
            }
        }
        return changed;
    }

    /** Gives {@code details} to the cards of {@code videoId} in {@code videos} that lack them. */
    @NonNull
    static List<Video> apply(@NonNull List<Video> videos, @NonNull String videoId, @NonNull Details details) {
        Known known = new Known();
        merge(known, details);
        List<Video> changed = new ArrayList<>();
        for (Video video : videos) {
            if (needsDetails(video) && videoId.equals(video.videoId) && apply(video, known)) {
                changed.add(video);
            }
        }
        return changed;
    }

    private void learn(Video video) {
        boolean time = isTime(video.badge);
        boolean info = !TextUtils.isEmpty(video.secondTitle);
        boolean author = !TextUtils.isEmpty(video.author);
        boolean channel = !TextUtils.isEmpty(video.channelId);
        if (!time && !info && !author && !channel) {
            return;
        }
        Known known = known(video.videoId);
        if (time) {
            known.time = video.badge;
        }
        if (info) {
            known.info = video.secondTitle;
        }
        if (author) {
            known.author = video.author;
        }
        if (channel) {
            known.channelId = video.channelId;
        }
    }

    private Known known(String videoId) {
        Known known = mKnown.get(videoId);
        if (known == null) {
            known = new Known();
            mKnown.put(videoId, known);
        }
        return known;
    }

    /** Adds a lookup's fields to what is known, without replacing anything already known. */
    private static void merge(Known known, Details details) {
        if (known.time == null) {
            known.time = details.time;
        }
        if (known.info == null) {
            known.info = details.info();
        }
        if (known.author == null) {
            known.author = details.author;
        }
        if (known.channelId == null) {
            known.channelId = details.channelId;
        }
    }

    /** Fills what {@code video} lacks from {@code known}; true when something changed. */
    private static boolean apply(Video video, Known known) {
        boolean changed = false;
        if (missesTime(video) && known.time != null) {
            video.badge = known.time;
            changed = true;
        }
        if (TextUtils.isEmpty(video.secondTitle) && !TextUtils.isEmpty(known.info)) {
            video.secondTitle = known.info;
            changed = true;
        }
        if (TextUtils.isEmpty(video.author) && known.author != null) {
            video.author = known.author;
            changed = true;
        }
        if (TextUtils.isEmpty(video.channelId) && known.channelId != null) {
            video.channelId = known.channelId;
            changed = true;
        }
        return changed;
    }

    /** A plain video card missing its time or its info line. */
    static boolean needsDetails(@Nullable Video video) {
        return isPlainVideo(video) && (missesTime(video) || TextUtils.isEmpty(video.secondTitle));
    }

    /** Not live, upcoming, a Short, a playlist, a chapter or a download: cards that show a time. */
    private static boolean isPlainVideo(@Nullable Video video) {
        return video != null && video.videoId != null
                && !video.isLive && !video.isUpcoming && !video.isShorts && !video.hasNewContent
                && !video.isPlaylistCard() && !video.isChapter && !video.isPendingDownload() && !video.isLocal();
    }

    private static boolean missesTime(Video video) {
        return video.badge == null || video.badge.isEmpty();
    }

    static boolean isTime(@Nullable String text) {
        return text != null && TIME.matcher(text).matches();
    }

    @Nullable
    private static String emptyToNull(@Nullable String text) {
        return text == null || text.trim().isEmpty() ? null : text.trim();
    }
}
