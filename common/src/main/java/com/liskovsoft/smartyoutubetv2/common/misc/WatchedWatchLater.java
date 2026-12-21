package com.liskovsoft.smartyoutubetv2.common.misc;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.BaseMenuPresenter;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;

import io.reactivex.rxjava3.disposables.Disposable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * NEWTUBE(watched-watch-later): takes videos you've watched off Watch later. Settings › App ›
 * Hidden videos picks how far a video has to be watched ({@link #getThreshold}, off by default),
 * and "Remove watched videos now" clears the ones already in the list ({@link #findWatched},
 * {@link #remove}). Signed in it edits the account's Watch later ("WL"); signed out, the phone's
 * own ({@link LocalWatchLater}).
 *
 * <p>Until 1.18 this was the core's on/off {@code CONTENT_WATCHED_WATCH_LATER} (remove past 95%),
 * which also hid videos watched past 80% whenever Watch later was listed. The threshold lives here
 * instead, and the old switch is turned into it once (on → 95%) and then kept off, so the list never
 * hides a video that is still in it.</p>
 */
public final class WatchedWatchLater {
    private static final String TAG = WatchedWatchLater.class.getSimpleName();
    public static final int OFF = 0;
    /** "Watched to the end": the player marks a video it ended as 100%; a second short of it counts. */
    public static final int TO_THE_END = 99;
    /** The choices offered, in order. */
    public static final int[] THRESHOLDS = {OFF, 80, 90, 95, TO_THE_END};
    /** What the clean-up uses while the automatic removal is off, and what the old switch meant. */
    public static final int CLEAN_UP_DEFAULT = 95;
    @VisibleForTesting
    static final String PREFS_NAME = "newtube_watched_watch_later";
    private static final String KEY_THRESHOLD = "threshold";
    /** Between two removals of a clean-up, so a long list isn't one burst of edits. */
    private static final long REMOVE_GAP_MS = 250;

    /** The core's old on/off switch. */
    @VisibleForTesting
    interface LegacySwitch {
        boolean isOn();

        void turnOff();
    }

    public interface OnFound {
        void onFound(@NonNull List<Video> watched);
    }

    public interface OnRemoved {
        /** @param removed how many went; fewer than asked when YouTube refused one (the rest stay) */
        void onRemoved(int removed);
    }

    public interface OnError {
        void onError(Throwable error);
    }

    @SuppressLint("StaticFieldLeak") // the application context
    private static volatile WatchedWatchLater sInstance;

    private final Context mContext;
    private final SharedPreferences mPrefs;
    private final LegacySwitch mLegacy;
    /** The old switch has been read (see {@link #migrateIfNeeded}). */
    private volatile boolean mMigrated;
    /** Videos this session already took off, or put back with Undo: not removed (again) until the app restarts. */
    private final Set<String> mHandled = Collections.synchronizedSet(new HashSet<>());

    public static WatchedWatchLater instance(@NonNull Context context) {
        if (sInstance == null) {
            synchronized (WatchedWatchLater.class) {
                if (sInstance == null) {
                    sInstance = new WatchedWatchLater(context.getApplicationContext(), new LegacySwitch() {
                        @Override
                        public boolean isOn() {
                            return MediaServiceData.instance().isContentHidden(MediaServiceData.CONTENT_WATCHED_WATCH_LATER);
                        }

                        @Override
                        public void turnOff() {
                            MediaServiceData.instance().setContentHidden(MediaServiceData.CONTENT_WATCHED_WATCH_LATER, false);
                        }
                    });
                }
            }
        }
        return sInstance;
    }

    @VisibleForTesting
    WatchedWatchLater(@NonNull Context context, @NonNull LegacySwitch legacy) {
        mContext = context;
        mPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        mLegacy = legacy;
        migrateIfNeeded();
    }

    /** Tests: the next {@link #instance} reads the file again. */
    @VisibleForTesting
    static void resetForTests() {
        sInstance = null;
    }

    /**
     * The old switch becomes 95% the first time, and is turned off every time it is found on: while
     * on, the core hides watched videos when it lists Watch later (a restored old backup turns it
     * back on).
     *
     * <p>The core's prefs exist only once the first screen has opened ({@code SplashPresenter}
     * creates {@code GlobalPreferences}); before that {@code MediaServiceData.instance()} throws.
     * A build that ran this from {@code Application.onCreate} crashed on every start, so a read that
     * is too early writes nothing and is tried again on the next use.</p>
     */
    private void migrateIfNeeded() {
        if (mMigrated) {
            return;
        }
        boolean legacyOn;
        try {
            legacyOn = mLegacy.isOn();
            if (legacyOn) {
                mLegacy.turnOff();
            }
        } catch (IllegalStateException notReady) {
            Log.w(TAG, "Old switch not readable yet: %s", notReady.getMessage());
            return;
        }
        if (!mPrefs.contains(KEY_THRESHOLD)) {
            mPrefs.edit().putInt(KEY_THRESHOLD, legacyOn ? CLEAN_UP_DEFAULT : OFF).apply();
        }
        mMigrated = true;
    }

    /** How far a video is watched before it leaves Watch later, in percent; {@link #OFF} for never. */
    public int getThreshold() {
        migrateIfNeeded();
        return mPrefs.getInt(KEY_THRESHOLD, OFF);
    }

    public void setThreshold(int percent) {
        migrateIfNeeded(); // first, or an old switch read later would overwrite the choice's effect
        mPrefs.edit().putInt(KEY_THRESHOLD, percent).apply();
    }

    /** The threshold the clean-up counts with: the chosen one, else {@link #CLEAN_UP_DEFAULT}. */
    public int getCleanUpThreshold() {
        int threshold = getThreshold();
        return threshold > OFF ? threshold : CLEAN_UP_DEFAULT;
    }

    @VisibleForTesting
    static boolean isWatched(float percentWatched, int threshold) {
        return threshold > OFF && percentWatched >= threshold;
    }

    // ---------------------------------------------------------------------------------------------
    // As you watch
    // ---------------------------------------------------------------------------------------------

    /**
     * The player saved the video's progress (it does so on pause, on leaving and at the end, so
     * this runs several times a video). Past the threshold, the video leaves Watch later once, with
     * a snackbar that can put it back.
     */
    public void onProgressSaved(@Nullable Video video) {
        if (!shouldRemove(video)) {
            return;
        }
        String videoId = video.videoId;
        mHandled.add(videoId);

        if (YouTubeSignInService.instance().isSigned()) {
            // Only answers when the video was in the list: most finished videos never were.
            MediaServiceManager.instance().removeFromWatchLaterPlaylist(video, () -> {
                BrowsePresenter.instance(mContext).onPlaylistEdited();
                announce(video, true);
            });
            return;
        }

        LocalWatchLater local = LocalWatchLater.instance(mContext);
        if (local.contains(videoId)) {
            local.remove(videoId);
            announce(video, false);
        }
    }

    @VisibleForTesting
    boolean shouldRemove(@Nullable Video video) {
        return video != null && video.videoId != null && !video.isLive
                && isWatched(video.percentWatched, getThreshold()) && !mHandled.contains(video.videoId);
    }

    private void announce(Video video, boolean account) {
        BaseMenuPresenter.showConfirmation(mContext, mContext.getString(R.string.removed_from_watch_later),
                mContext.getString(R.string.action_undo), () -> {
                    mHandled.add(video.videoId);
                    if (account) {
                        MediaServiceManager.instance().addToWatchLaterPlaylist(video);
                        BrowsePresenter.instance(mContext).onPlaylistEdited();
                    } else {
                        LocalWatchLater.instance(mContext).add(video);
                    }
                });
    }

    // ---------------------------------------------------------------------------------------------
    // Clean-up
    // ---------------------------------------------------------------------------------------------

    /**
     * The videos in Watch later watched at least {@link #getCleanUpThreshold}, by YouTube's progress
     * or the phone's own (whichever is further), in the list's order. The account's list is read
     * up to {@link AccountWatchLater#MAX_VIDEOS}, like the marks on feed cards.
     *
     * @return the read under way, null when it answered right away (signed out)
     */
    @Nullable
    public Disposable findWatched(@NonNull OnFound onFound, @NonNull OnError onError) {
        int threshold = getCleanUpThreshold();
        if (!YouTubeSignInService.instance().isSigned()) {
            List<Video> watched = new ArrayList<>();
            for (Video video : LocalWatchLater.instance(mContext).list()) {
                if (isWatched(Math.max(video.percentWatched, localPercent(video.videoId)), threshold)) {
                    watched.add(video);
                }
            }
            onFound.onFound(watched);
            return null;
        }

        return RxHelper.fromCallable(WatchedWatchLater::readAccountWatchLater).subscribe(
                items -> {
                    // On the main thread: the phone's saved progress is kept there.
                    List<Video> watched = new ArrayList<>();
                    for (MediaItem item : items) {
                        if (isWatched(Math.max(item.getPercentWatched(), localPercent(item.getVideoId())), threshold)) {
                            watched.add(Video.from(item));
                        }
                    }
                    onFound.onFound(watched);
                },
                onError::onError);
    }

    /** Off the main thread: the account's Watch later, page by page. */
    private static List<MediaItem> readAccountWatchLater() {
        YouTubeSignInService.instance().checkAuth();
        ContentService service = YouTubeServiceManager.instance().getContentService();
        Video watchLater = new Video();
        watchLater.playlistId = AccountWatchLater.PLAYLIST_ID;

        List<MediaItem> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        MediaGroup group = service.getGroupObserve(SimpleMediaItem.from(watchLater)).firstElement().blockingGet();
        while (group != null) {
            List<MediaItem> page = group.getMediaItems();
            if (page != null) {
                for (MediaItem item : page) {
                    if (item != null && item.getVideoId() != null && seen.add(item.getVideoId())) {
                        items.add(item);
                    }
                }
            }
            if (seen.size() >= AccountWatchLater.MAX_VIDEOS || group.getNextPageKey() == null) {
                break;
            }
            group = service.continueGroupObserve(group).firstElement().blockingGet();
        }
        Log.d(TAG, "Clean-up read: %s videos", items.size());
        return items;
    }

    private float localPercent(@Nullable String videoId) {
        VideoStateService.State state = videoId != null ? VideoStateService.instance(mContext).getByVideoId(videoId) : null;
        if (state == null || state.durationMs <= 0) {
            return -1;
        }
        return state.positionMs * 100f / state.durationMs;
    }

    /**
     * Takes the videos off Watch later one at a time, stopping at the first one YouTube refuses.
     *
     * @return the removal under way, null when it finished right away (signed out)
     */
    @Nullable
    public Disposable remove(@NonNull List<Video> videos, @NonNull OnRemoved onRemoved) {
        if (!YouTubeSignInService.instance().isSigned()) {
            LocalWatchLater local = LocalWatchLater.instance(mContext);
            for (Video video : videos) {
                local.remove(video.videoId);
            }
            onRemoved.onRemoved(videos.size());
            return null;
        }

        List<String> ids = new ArrayList<>();
        for (Video video : videos) {
            ids.add(video.videoId);
        }
        return RxHelper.fromCallable(() -> removeFromAccount(ids)).subscribe(
                removed -> {
                    MediaServiceManager service = MediaServiceManager.instance();
                    for (String id : removed) {
                        service.setWatchLaterMark(id, false);
                    }
                    BrowsePresenter.instance(mContext).onPlaylistEdited();
                    onRemoved.onRemoved(removed.size());
                },
                error -> onRemoved.onRemoved(0));
    }

    /** Off the main thread. */
    private static List<String> removeFromAccount(List<String> ids) {
        MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
        List<String> removed = new ArrayList<>();
        for (String id : ids) {
            try {
                if (!removed.isEmpty()) {
                    Thread.sleep(REMOVE_GAP_MS);
                }
                service.removeFromPlaylistObserve(AccountWatchLater.PLAYLIST_ID, id).ignoreElements().blockingAwait();
                removed.add(id);
            } catch (Throwable error) {
                Log.e(TAG, "Clean-up stopped after %s of %s: %s", removed.size(), ids.size(), error.getMessage());
                break;
            }
        }
        return removed;
    }
}
