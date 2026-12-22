package com.newtube.mobile.downloads;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.BaseMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.playback.PlayingReturn;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Settings › Downloads › "Delete watched videos": a downloaded video watched past the chosen
 * percentage is deleted once the player has left it.
 *
 * <p>Passing the percentage only <b>marks</b> the download ({@link DownloadPrefs#getWatchedPending},
 * on disk, so closing the app at the credits still counts). The file goes in {@link #sweep}, never
 * while its video is open in the player, the mini player or PiP, and only after an Undo has been
 * offered for {@link #GRACE_MS}: a deleted file can't be brought back. Seeking back below the
 * percentage takes the mark off. Audio downloads are left alone. Main thread only.
 */
public final class WatchedDownloads {
    /** From leaving the video to the check, so a closing or switching player has settled. */
    @VisibleForTesting
    static final long SETTLE_MS = 1_000;
    /** From the Undo message to the deletion: longer than the message can take to show and leave. */
    @VisibleForTesting
    static final long GRACE_MS = 8_000;

    @VisibleForTesting
    interface OpenVideo {
        boolean isOpen(String videoId);
    }

    @SuppressLint("StaticFieldLeak") // the application context
    private static WatchedDownloads sInstance;

    private final Context mContext;
    private final OpenVideo mOpenVideo;
    private final Executor mDeleter;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mSweep = this::sweep;
    /** Offered an Undo, waiting for {@link #GRACE_MS}. */
    private final Set<String> mAnnounced = new HashSet<>();
    /** Kept with Undo: not marked again until the app restarts. */
    private final Set<String> mKept = new HashSet<>();

    public static WatchedDownloads instance(@NonNull Context context) {
        if (sInstance == null) {
            sInstance = new WatchedDownloads(context.getApplicationContext(), PlayingReturn::isOpen,
                    Executors.newSingleThreadExecutor(r -> {
                        Thread thread = new Thread(r, "retube-watched-downloads");
                        thread.setDaemon(true);
                        return thread;
                    }));
        }
        return sInstance;
    }

    @VisibleForTesting
    WatchedDownloads(@NonNull Context context, @NonNull OpenVideo openVideo, @NonNull Executor deleter) {
        mContext = context;
        mOpenVideo = openVideo;
        mDeleter = deleter;
    }

    /** The player saved this video's progress ({@code percentWatched} is up to date). */
    void onProgressSaved(@Nullable Video video) {
        if (video == null || video.videoId == null || video.isLive || !DownloadPrefs.isDeleteWatchedEnabled(mContext)) {
            return;
        }
        boolean watched = video.percentWatched >= DownloadPrefs.getDeleteWatchedPercent(mContext);
        Set<String> pending = DownloadPrefs.getWatchedPending(mContext);
        boolean changed = false;
        for (DownloadItem item : DownloadRegistry.instance(mContext).items()) {
            if (isCopyWatched(item, video) && !mKept.contains(item.id)) {
                changed |= watched ? pending.add(item.id) : pending.remove(item.id);
            }
        }
        if (changed) {
            DownloadPrefs.setWatchedPending(mContext, pending);
        }
        if (!pending.isEmpty()) {
            sweepSoon();
        }
    }

    /** Playing a file watches that file; streaming the video watches every video copy of it. */
    private static boolean isCopyWatched(DownloadItem item, Video video) {
        return item.isDone() && !item.isAudioOnly() && item.videoId.equals(video.videoId)
                && (!video.isLocal() || video.localUri.equals(item.outputUri));
    }

    /** Looks for marked downloads the player has left: after a progress save, and when the app is opened. */
    public void sweepSoon() {
        mHandler.removeCallbacks(mSweep);
        mHandler.postDelayed(mSweep, SETTLE_MS);
    }

    private void sweep() {
        Set<String> pending = DownloadPrefs.getWatchedPending(mContext);
        List<String> ready = new ArrayList<>();
        boolean gone = false;
        for (String id : new ArrayList<>(pending)) {
            DownloadItem item = DownloadRegistry.instance(mContext).find(id);
            if (item == null || !item.isDone()) { // deleted by hand meanwhile
                gone |= pending.remove(id);
            } else if (!mAnnounced.contains(id) && !mOpenVideo.isOpen(item.videoId)) {
                ready.add(id);
            }
        }
        if (gone) {
            DownloadPrefs.setWatchedPending(mContext, pending);
        }
        if (ready.isEmpty()) {
            return;
        }

        mAnnounced.addAll(ready);
        BaseMenuPresenter.showConfirmation(mContext,
                mContext.getResources().getQuantityString(R.plurals.mobile_download_deleting_watched, ready.size(), ready.size()),
                mContext.getString(R.string.action_undo), () -> keep(ready));
        mHandler.postDelayed(() -> deleteMarked(ready), GRACE_MS);
    }

    private void keep(List<String> ids) {
        mKept.addAll(ids);
        Set<String> pending = DownloadPrefs.getWatchedPending(mContext);
        pending.removeAll(ids);
        DownloadPrefs.setWatchedPending(mContext, pending);
    }

    private void deleteMarked(List<String> ids) {
        mAnnounced.removeAll(ids);
        Set<String> pending = DownloadPrefs.getWatchedPending(mContext);
        for (String id : ids) {
            DownloadItem item = DownloadRegistry.instance(mContext).find(id);
            // No longer marked (Undo, seeked back, setting turned off), or opened again: it stays,
            // and a mark still there is looked at again when the player leaves it.
            if (item == null || !pending.contains(id) || mOpenVideo.isOpen(item.videoId)) {
                continue;
            }
            pending.remove(id);
            forgetFile(item.outputUri);
            NetPath.log("download watched, deleting video=" + item.videoId);
            mDeleter.execute(() -> DownloadMenu.delete(mContext, item));
        }
        DownloadPrefs.setWatchedPending(mContext, pending);
    }

    /** Previous in the play queue must stream the video now, not open a file that is gone. */
    private static void forgetFile(@Nullable String uri) {
        for (Video queued : Playlist.instance().getAll()) {
            if (queued != null && uri != null && uri.equals(queued.localUri)) {
                queued.localUri = null;
                queued.downloadId = null;
            }
        }
    }
}
