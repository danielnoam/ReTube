package com.newtube.mobile.downloads;

import android.content.Context;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylists;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalWatchLater;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.io.IOException;

import io.reactivex.rxjava3.core.Observable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A playlist to download: which one it is, and every video in it.
 *
 * <p>The playlist page only holds the pages scrolled to so far; a playlist download wants all of
 * them, so {@link #fetchAll} walks the continuations itself, the same requests scrolling makes.
 * A phone (local) playlist is read from the phone.
 */
public final class PlaylistSource {
    /** YouTube's own limit for a playlist; also the most videos one download takes. */
    static final int MAX_VIDEOS = 5000;
    private static final int MAX_PAGES = 250;
    /** The phone's own Watch later (signed out), as if it were a phone playlist: LocalWatchLater holds it. */
    public static final String LOCAL_WATCH_LATER = LocalPlaylists.ID_PREFIX + "watch-later";

    /** The playlist id, or null when the card only carries a page key (can't be kept in sync). */
    @Nullable public final String playlistId;
    public final String title;
    @Nullable private final Video mCard;

    private PlaylistSource(@Nullable String playlistId, String title, @Nullable Video card) {
        this.playlistId = playlistId;
        this.title = title;
        mCard = card;
    }

    /** The playlist behind a playlist card or the opener of a playlist page; null when it isn't one. */
    @Nullable
    public static PlaylistSource from(@Nullable Video card) {
        if (card == null) {
            return null;
        }
        String id = card.getCardPlaylistId();
        if (id == null && card.mediaItem == null && card.getReloadPageKey() == null) {
            return null;
        }
        String title = card.getTitle();
        return new PlaylistSource(id, title != null && !title.isEmpty() ? title : String.valueOf(id), card);
    }

    /** A playlist kept in sync, known only by its id. */
    static PlaylistSource stored(String playlistId, String title) {
        return new PlaylistSource(playlistId, title, null);
    }

    public boolean isLocal() {
        return LocalPlaylists.isLocalId(playlistId);
    }

    /** Only a playlist with an id can be fetched again later. */
    public boolean canSync() {
        return playlistId != null;
    }

    /**
     * Every video in the playlist, in its order, without duplicates. Blocking: call it off the
     * main thread. Stops at {@link #MAX_VIDEOS}.
     */
    @WorkerThread
    public List<Video> fetchAll(Context context) throws IOException {
        List<Video> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        if (isLocal()) {
            for (Video video : localVideos(context)) {
                add(result, seen, video);
            }
            return result;
        }

        ContentService service = YouTubeServiceManager.instance().getContentService();
        MediaGroup group;
        try {
            group = firstPage(service);
            int pages = 0;
            while (group != null && pages++ < MAX_PAGES && result.size() < MAX_VIDEOS) {
                List<MediaItem> items = group.getMediaItems();
                if (items != null) {
                    for (MediaItem item : items) {
                        add(result, seen, Video.from(item));
                    }
                }
                if (group.getNextPageKey() == null) {
                    break;
                }
                group = firstOrNull(service.continueGroupObserve(group));
            }
        } catch (RuntimeException e) {
            throw new IOException("playlist not loaded: " + e.getMessage(), e);
        }
        if (result.isEmpty() && group == null) {
            throw new IOException("playlist not loaded");
        }
        return result;
    }

    /** The playlist's first videos, for Play all and Shuffle: one request. Empty: nothing to play. */
    @WorkerThread
    public List<Video> fetchFirstPage(Context context) {
        List<Video> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (isLocal()) {
            for (Video video : localVideos(context)) {
                add(result, seen, video);
            }
            return result;
        }
        MediaGroup group = firstPage(YouTubeServiceManager.instance().getContentService());
        if (group != null && group.getMediaItems() != null) {
            for (MediaItem item : group.getMediaItems()) {
                add(result, seen, Video.from(item));
            }
        }
        return result;
    }

    private List<Video> localVideos(Context context) {
        return LOCAL_WATCH_LATER.equals(playlistId) ? LocalWatchLater.instance(context).list()
                : LocalPlaylists.instance(context).videos(playlistId);
    }

    /** The first page, asked the way the playlist page asks (ChannelUploadsPresenter.obtainUploadsObservable). */
    @Nullable
    private MediaGroup firstPage(ContentService service) {
        if (mCard == null) {
            Video probe = new Video();
            probe.playlistId = playlistId;
            probe.title = title;
            return firstOrNull(service.getGroupObserve(SimpleMediaItem.from(probe)));
        }
        MediaItem mediaItem = mCard.mediaItem != null ? mCard.mediaItem : SimpleMediaItem.from(mCard);
        if (mCard.hasNestedItems() || mCard.isChannel() || (mCard.hasPlaylist() && !mCard.hasVideo())
                || mCard.isPlaylistAsChannel()) {
            return firstOrNull(service.getGroupObserve(mediaItem));
        }
        if (mCard.hasReloadPageKey()) {
            return firstOrNull(service.getGroupObserve(mCard.getReloadPageKey()));
        }
        if (playlistId != null) {
            Video probe = new Video();
            probe.playlistId = playlistId;
            probe.title = title;
            return firstOrNull(service.getGroupObserve(SimpleMediaItem.from(probe)));
        }
        return null;
    }

    /** The one group a content call emits, or null when it emits none (an empty page). */
    @Nullable
    private static MediaGroup firstOrNull(@Nullable Observable<MediaGroup> observable) {
        if (observable == null) {
            return null;
        }
        List<MediaGroup> groups = observable.take(1).toList().blockingGet();
        return groups.isEmpty() ? null : groups.get(0);
    }

    private static void add(List<Video> result, Set<String> seen, @Nullable Video video) {
        if (video == null || video.videoId == null || result.size() >= MAX_VIDEOS || !seen.add(video.videoId)) {
            return;
        }
        result.add(video);
    }
}
