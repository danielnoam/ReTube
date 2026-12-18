package com.liskovsoft.smartyoutubetv2.common.misc;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * NEWTUBE(watch-later-marks): which videos are in the signed-in account's Watch later, so a feed
 * card can show it is saved without asking YouTube about each video. The playlist ("WL") is read
 * page by page in the background, the first {@link #MAX_VIDEOS} in the playlist's own order, and
 * read again once it is older than {@link #STALE_MS}. Owned by {@link MediaServiceManager}, whose
 * marks for videos saved or removed in this session win over it.
 *
 * <p>Main thread only: RxHelper delivers every page there.</p>
 */
public final class AccountWatchLater {
    private static final String TAG = AccountWatchLater.class.getSimpleName();
    public static final String PLAYLIST_ID = "WL";
    /** The most videos read, so a huge list costs at most ten requests (100 a page). */
    public static final int MAX_VIDEOS = 1000;
    public static final long STALE_MS = 15 * 60 * 1000L;

    /** The known list changed: cards showing the mark should draw it again. */
    public interface Listener {
        void onAccountWatchLaterChanged();
    }

    interface OnLoaded {
        void onLoaded(long startedAtMs);
    }

    @Nullable
    private final ContentService mContentService;
    /** Held weakly: a screen's adapter keeps its own listener, and goes away with it. */
    private final Set<Listener> mListeners = Collections.newSetFromMap(new WeakHashMap<>());
    private Set<String> mIds = Collections.emptySet();
    private boolean mHasList;
    /** The whole playlist fit in {@link #mIds}: a video not in it is not in Watch later. */
    private boolean mComplete;
    private long mLoadedAtMs;
    /** The load in progress (null: none). */
    @Nullable
    private Set<String> mPending;
    private long mPendingStartedAtMs;
    @Nullable
    private OnLoaded mOnLoaded;
    @Nullable
    private Disposable mAction;

    AccountWatchLater(@Nullable ContentService contentService) {
        mContentService = contentService;
    }

    /** True or false when the loaded list says; null when nothing is loaded or the list was cut off. */
    @Nullable
    public Boolean isSaved(@Nullable String videoId) {
        if (videoId == null || !mHasList) {
            return null;
        }
        if (mIds.contains(videoId)) {
            return true;
        }
        return mComplete ? false : null;
    }

    public void addListener(@NonNull Listener listener) {
        mListeners.add(listener);
    }

    public void removeListener(@NonNull Listener listener) {
        mListeners.remove(listener);
    }

    /** Reads the playlist unless a read is under way or the last one is fresh. */
    void refreshIfStale(long nowMs, @Nullable OnLoaded onLoaded) {
        if (mContentService == null || mPending != null) {
            return;
        }
        if (mHasList && nowMs - mLoadedAtMs < STALE_MS) {
            return;
        }
        begin(nowMs, onLoaded);
        Video watchLater = new Video();
        watchLater.playlistId = PLAYLIST_ID;
        MediaItem item = SimpleMediaItem.from(watchLater);
        request(mContentService.getGroupObserve(item));
    }

    /** Another account, or none: forget the list and stop any read. */
    void reset() {
        RxHelper.disposeActions(mAction);
        mAction = null;
        mPending = null;
        mOnLoaded = null;
        boolean had = mHasList;
        mIds = Collections.emptySet();
        mHasList = false;
        mComplete = false;
        mLoadedAtMs = 0;
        if (had) {
            notifyListeners();
        }
    }

    @VisibleForTesting
    void begin(long startedAtMs, @Nullable OnLoaded onLoaded) {
        mPending = new LinkedHashSet<>();
        mPendingStartedAtMs = startedAtMs;
        mOnLoaded = onLoaded;
    }

    private void request(Observable<MediaGroup> page) {
        final Set<String> pending = mPending;
        final boolean[] delivered = {false};
        mAction = page.subscribe(
                group -> {
                    if (pending != mPending) {
                        return; // reset, or a newer read
                    }
                    delivered[0] = true;
                    boolean hasMore = group != null && group.getNextPageKey() != null;
                    if (addPage(idsOf(group), hasMore) && mContentService != null) {
                        request(mContentService.continueGroupObserve(group));
                    }
                },
                error -> {
                    if (pending == mPending) {
                        Log.e(TAG, "Watch later read failed: %s", error.getMessage());
                        mPending = null; // keep what was known; the next resume tries again
                        mOnLoaded = null;
                    }
                },
                () -> {
                    if (!delivered[0] && pending == mPending) {
                        finish(true); // no further page
                    }
                });
    }

    /**
     * Adds one page's video ids to the read under way.
     *
     * @return true when the next page should be read
     */
    @VisibleForTesting
    boolean addPage(@NonNull List<String> ids, boolean hasMore) {
        Set<String> pending = mPending;
        if (pending == null) {
            return false;
        }
        boolean cutOff = false;
        for (String id : ids) {
            if (pending.contains(id)) {
                continue;
            }
            if (pending.size() >= MAX_VIDEOS) {
                cutOff = true;
                break;
            }
            pending.add(id);
        }
        if (cutOff || (hasMore && pending.size() >= MAX_VIDEOS)) {
            finish(false);
            return false;
        }
        if (!hasMore) {
            finish(true);
            return false;
        }
        return true;
    }

    private void finish(boolean complete) {
        Set<String> pending = mPending;
        if (pending == null) {
            return;
        }
        mIds = Collections.unmodifiableSet(pending);
        mPending = null;
        mHasList = true;
        mComplete = complete;
        mLoadedAtMs = mPendingStartedAtMs;
        OnLoaded onLoaded = mOnLoaded;
        mOnLoaded = null;
        if (onLoaded != null) {
            onLoaded.onLoaded(mPendingStartedAtMs);
        }
        notifyListeners();
    }

    private void notifyListeners() {
        for (Listener listener : new ArrayList<>(mListeners)) {
            listener.onAccountWatchLaterChanged();
        }
    }

    @NonNull
    private static List<String> idsOf(@Nullable MediaGroup group) {
        List<String> ids = new ArrayList<>();
        List<MediaItem> items = group != null ? group.getMediaItems() : null;
        if (items != null) {
            for (MediaItem item : items) {
                if (item != null && item.getVideoId() != null) {
                    ids.add(item.getVideoId());
                }
            }
        }
        return ids;
    }
}
