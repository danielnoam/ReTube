package com.newtube.mobile.ui.playlist;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.QueuePlaybackMode;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylists;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.downloads.PlaylistSource;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.util.List;
import java.util.Random;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * NEWTUBE(playlist-menu): Play all and Shuffle for a playlist whose videos aren't on screen: loads
 * its first page (as its page would), then opens a video in the playlist's queue, the way the
 * playlist page's own buttons do.
 */
final class PlaylistPlay {
    private static final long SLOW_NOTICE_MS = 700;

    private PlaylistPlay() {
    }

    static Disposable start(@NonNull Context context, @NonNull Video card, boolean shuffle) {
        String playlistId = card.getCardPlaylistId();
        if (card.videoId != null) { // a mix: its card is its first video
            open(context, inPlaylist(card, playlistId), playlistId, shuffle);
            return Disposable.disposed();
        }
        Context app = context.getApplicationContext();
        PlaylistSource source = PlaylistSource.from(card);
        if (source == null) {
            return Disposable.disposed();
        }

        Handler main = new Handler(Looper.getMainLooper());
        Runnable slowNotice = () -> MobileSnackbar.show(context, R.string.mobile_download_playlist_loading);
        main.postDelayed(slowNotice, SLOW_NOTICE_MS);
        return Single.fromCallable(() -> source.fetchFirstPage(app))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .doFinally(() -> main.removeCallbacks(slowNotice))
                .subscribe(videos -> {
                    if (videos.isEmpty()) {
                        MobileSnackbar.show(context, R.string.mobile_playlist_nothing_to_play);
                    } else if (source.isLocal()) {
                        LocalPlaylists.play(context, videos, null, shuffle);
                    } else {
                        Video first = videos.get(shuffle ? new Random().nextInt(videos.size()) : 0);
                        open(context, inPlaylist(first, playlistId), playlistId, shuffle);
                    }
                }, error -> MobileSnackbar.show(context, R.string.mobile_download_playlist_failed));
    }

    private static void open(Context context, Video video, String playlistId, boolean shuffle) {
        if (shuffle) {
            QueuePlaybackMode.shuffle(playlistId);
        } else if (QueuePlaybackMode.coversQueueOf(video)) {
            QueuePlaybackMode.clear(); // Play all after Shuffle of the same playlist: in order again
        }
        PlaybackPresenter.instance(context).openVideo(video);
    }

    /** Some rows come without their playlist's id, and would play alone. */
    @VisibleForTesting
    static Video inPlaylist(@NonNull Video video, String playlistId) {
        if (playlistId == null || playlistId.equals(video.getPlaylistId())) {
            return video;
        }
        Video copy = Video.from(video);
        copy.playlistId = playlistId;
        return copy;
    }
}
