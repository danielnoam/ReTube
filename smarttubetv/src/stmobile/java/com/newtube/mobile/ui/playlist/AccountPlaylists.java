package com.newtube.mobile.ui.playlist;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.annotation.WorkerThread;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylistsCopy;
import com.liskovsoft.youtubeapi.playlist.PlaylistService;
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistGroupServiceImpl;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * NEWTUBE(playlist-menu): what the signed-in account's playlists are - the ones it made and the
 * ones it saved - and saving, un-saving and deleting one.
 *
 * <p>"Whose is it" matters for more than the wording: MediaServiceCore has one call that takes a
 * playlist off the account, and on a playlist the account MADE it deletes it for good. So
 * {@link #unsave} asks YouTube again right before, and refuses unless YouTube says it isn't the
 * account's own.</p>
 *
 * <p>It asks {@link PlaylistService} itself, not {@code PlaylistServiceWrapper}: the wrapper mixes
 * phone-side copies of playlists (saved ones too) into the account's own list, and quietly removes
 * nothing when it doesn't find the playlist among the first page of cards.</p>
 */
final class AccountPlaylists {
    private static final String TAG = AccountPlaylists.class.getSimpleName();
    /** The menu waits for this; past it, it opens without knowing. */
    private static final long LOOKUP_TIMEOUT_MS = 4_000;
    private static final long FRESH_MS = 60_000;

    /** One look at the account's playlists. */
    static final class Lists {
        /** YouTube answered with the playlists the account made; false: nobody's playlist is known. */
        final boolean ownKnown;
        final Set<String> own;
        /** Every playlist in the Playlists section: made and saved. */
        final Set<String> listed;

        Lists(boolean ownKnown, Set<String> own, Set<String> listed) {
            this.ownKnown = ownKnown;
            this.own = own;
            this.listed = listed;
        }
    }

    private static final Lists UNKNOWN = new Lists(false, Collections.emptySet(), Collections.emptySet());

    @Nullable private static Lists sLast;
    @Nullable private static String sLastAccount;
    private static long sLastMs;

    private AccountPlaylists() {
    }

    /** Never fails: what couldn't be asked is unknown. On the main thread. */
    static Single<Lists> lookup() {
        String account = LocalPlaylistsCopy.accountKey();
        Lists last = sLast;
        if (last != null && account.equals(sLastAccount) && System.currentTimeMillis() - sLastMs < FRESH_MS) {
            return Single.just(last);
        }
        Single<Set<String>> listed = Single.fromCallable(AccountPlaylists::fetchListed)
                .subscribeOn(Schedulers.io())
                .onErrorReturn(error -> {
                    Log.e(TAG, "Playlists: %s", error.getMessage());
                    return Collections.emptySet();
                });
        // On its own, so that one failing leaves what the other knows.
        Single<Lists> own = Single.fromCallable(() -> ownOf(fetchOwn()))
                .subscribeOn(Schedulers.io())
                .onErrorReturn(error -> {
                    Log.e(TAG, "Own playlists: %s", error.getMessage());
                    return UNKNOWN;
                });
        return Single.zip(own, listed, (made, all) -> new Lists(made.ownKnown, made.own, all))
                .timeout(LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .onErrorReturn(error -> {
                    Log.e(TAG, "Lookup: %s", error.getMessage());
                    return UNKNOWN;
                })
                .observeOn(AndroidSchedulers.mainThread())
                .doOnSuccess(lists -> {
                    if (lists.ownKnown) {
                        sLast = lists;
                        sLastAccount = account;
                        sLastMs = System.currentTimeMillis();
                    }
                });
    }

    /** The account's playlists changed: the next menu asks again. */
    static void forget() {
        sLast = null;
    }

    static Completable save(@NonNull String playlistId) {
        return write(() -> service().savePlaylist(playlistId));
    }

    /** Takes someone else's playlist off the account; fails, touching nothing, when it may be its own. */
    static Completable unsave(@NonNull String playlistId) {
        return write(() -> {
            Lists now = ownOf(fetchOwn());
            if (!now.ownKnown || now.own.contains(playlistId)) {
                throw new IllegalStateException("not known to be someone else's: " + playlistId);
            }
            remove(playlistId);
        });
    }

    /** Deletes a playlist the account made, for good. */
    static Completable delete(@NonNull String playlistId) {
        return write(() -> remove(playlistId));
    }

    @WorkerThread
    private static void remove(@NonNull String playlistId) {
        service().removePlaylist(playlistId);
        PlaylistGroupServiceImpl.removePlaylistGroup(playlistId); // the wrapper's phone-side copy, if any
    }

    private static Completable write(@NonNull io.reactivex.rxjava3.functions.Action action) {
        return Completable.fromAction(action)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .doOnTerminate(AccountPlaylists::forget);
    }

    @WorkerThread
    private static PlaylistService service() {
        YouTubeSignInService.instance().checkAuth();
        return new PlaylistService();
    }

    @WorkerThread
    @Nullable
    private static List<PlaylistInfo> fetchOwn() {
        return service().getPlaylistsInfo(null);
    }

    @WorkerThread
    private static Set<String> fetchListed() {
        MediaGroup group = YouTubeServiceManager.instance().getContentService().getPlaylistsObserve().blockingFirst();
        Set<String> ids = new HashSet<>();
        if (group.getMediaItems() != null) {
            for (MediaItem item : group.getMediaItems()) {
                String id = item != null ? Video.from(item).getCardPlaylistId() : null;
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    /** YouTube's "add to playlist" list: Watch later, then every playlist the account made. */
    @VisibleForTesting
    static Lists ownOf(@Nullable List<PlaylistInfo> infos) {
        if (!LocalPlaylistsCopy.answered(infos)) {
            return UNKNOWN;
        }
        Set<String> own = new HashSet<>();
        for (PlaylistInfo info : infos) {
            if (info != null && info.getPlaylistId() != null) {
                own.add(info.getPlaylistId());
            }
        }
        return new Lists(true, own, Collections.emptySet());
    }
}
