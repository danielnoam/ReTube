package com.newtube.mobile.downloads;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.common.MetaSeparator;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * "Download playlist" (the playlist page's Download button, a playlist card's menu): load every
 * video of the playlist, offer one quality for all of them, check the size, and queue them.
 *
 * <p>Each video is queued unresolved ({@link DownloadItem#pending}); its formats are fetched when
 * its turn comes, and a video without the chosen quality gets the highest one below it. Videos
 * already downloaded (or downloading) at the same kind, and live or upcoming ones, are skipped.
 * Files go to a folder named after the playlist.
 */
public final class PlaylistDownload {
    private static final long SLOW_FETCH_NOTICE_MS = 700;
    /** On mobile data, a batch this big (videos or bytes) asks first. */
    private static final int METERED_ASK_VIDEOS = 10;
    private static final long METERED_ASK_BYTES = 1024L * 1024L * 1024L;

    @Nullable private static Disposable sFetch;

    private PlaylistDownload() {
    }

    /** True when a card stands for a playlist this can download. */
    public static boolean canDownload(@Nullable Video card) {
        return card != null && !card.hasVideo() && PlaylistSource.from(card) != null;
    }

    public static void show(Context context, @Nullable Video card) {
        PlaylistSource source = PlaylistSource.from(card);
        if (context == null || source == null) {
            return;
        }
        Context app = context.getApplicationContext();
        RxHelper.disposeActions(sFetch);

        Handler main = new Handler(Looper.getMainLooper());
        Runnable slowNotice = () -> MobileSnackbar.show(context, R.string.mobile_download_playlist_loading);
        main.postDelayed(slowNotice, SLOW_FETCH_NOTICE_MS);

        sFetch = Observable.fromCallable(() -> source.fetchAll(app))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(videos -> {
                    main.removeCallbacks(slowNotice);
                    present(context, source, videos);
                }, error -> {
                    main.removeCallbacks(slowNotice);
                    MobileSnackbar.show(context, R.string.mobile_download_playlist_failed);
                });
    }

    /** The playlist id a card stands for (what sync is keyed by), or null. */
    @Nullable
    public static String playlistIdOf(@Nullable Video card) {
        return card != null ? PlaylistSource.idOf(card) : null;
    }

    /**
     * The Download button of a playlist kept in sync: when it was last checked, Check now, Stop
     * keeping in sync, and Download playlist (for videos deleted since, or another quality).
     */
    public static void showSynced(Context context, Video card) {
        String playlistId = playlistIdOf(card);
        PlaylistSync.Entry entry = PlaylistSync.get(context, playlistId);
        if (entry == null) {
            show(context, card);
            return;
        }
        Context app = context.getApplicationContext();
        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_sync_check),
                option -> {
                    dialog.closeDialog();
                    RxHelper.disposeActions(sFetch);
                    sFetch = Observable.fromCallable(() -> PlaylistSync.sync(app, entry))
                            .subscribeOn(Schedulers.io())
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe(queued -> showSyncResult(context, queued, true),
                                    error -> MobileSnackbar.show(context, R.string.mobile_download_playlist_failed));
                }));
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_playlist_button),
                option -> {
                    dialog.closeDialog();
                    show(context, card);
                }));
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_sync_stop),
                option -> {
                    dialog.closeDialog();
                    PlaylistSync.disable(context, entry.playlistId);
                    MobileSnackbar.show(context, R.string.mobile_download_sync_stopped);
                }));
        dialog.showDialog(entry.title + "\n" + syncSummary(context, entry));
    }

    /** "Kept in sync · 720p · checked 2 hours ago". */
    public static String syncSummary(Context context, PlaylistSync.Entry entry) {
        String summary = context.getString(R.string.mobile_download_playlist_synced)
                + MetaSeparator.DOT + qualityLabel(context, entry.quality);
        if (entry.lastSyncMs > 0) {
            summary += MetaSeparator.DOT + context.getString(R.string.mobile_download_sync_checked,
                    android.text.format.DateUtils.getRelativeTimeSpanString(entry.lastSyncMs,
                            System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS));
        }
        return summary;
    }

    /** Opening a synced playlist's page checks it for new videos, unless it was checked within the hour. */
    public static void syncOnOpen(Context context, @Nullable String playlistId) {
        PlaylistSync.Entry entry = PlaylistSync.get(context, playlistId);
        if (entry == null || System.currentTimeMillis() - entry.lastSyncMs < PlaylistSync.RECHECK_ON_OPEN_MS) {
            return;
        }
        Context app = context.getApplicationContext();
        // Not sFetch: a sheet the user opens meanwhile must not cancel this quiet check, nor it the sheet.
        Disposable ignored = Observable.fromCallable(() -> PlaylistSync.sync(app, entry))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(queued -> showSyncResult(context, queued, false), error -> {
                });
    }

    private static void showSyncResult(Context context, int queued, boolean always) {
        if (queued > 0) {
            MobileSnackbar.show(context, context.getResources().getQuantityString(
                    R.plurals.mobile_download_sync_new, queued, queued),
                    context.getString(R.string.mobile_download_view), () -> DownloadPicker.openDownloads(context));
        } else if (always) {
            MobileSnackbar.show(context, R.string.mobile_download_sync_none);
        }
    }

    private static final class Sheet {
        int quality;
        boolean sync;
    }

    private static void present(Context context, PlaylistSource source, List<Video> videos) {
        List<Video> playable = playable(videos);
        if (playable.isEmpty()) {
            MobileSnackbar.show(context, R.string.mobile_download_playlist_empty);
            return;
        }

        Sheet sheet = new Sheet();
        sheet.quality = DownloadPrefs.getDefaultQuality(context);
        sheet.sync = source.canSync() && PlaylistSync.isSynced(context, source.playlistId);

        AppDialogPresenter dialog = AppDialogPresenter.instance(context);

        // The default quality is shared with single downloads: its row leads to where it is set.
        dialog.appendSingleButton(UiOptionItem.from(
                context.getString(R.string.mobile_download_playlist_default,
                        qualityLabel(context, DownloadPrefs.getDefaultQuality(context))),
                context.getString(R.string.mobile_download_playlist_default_desc),
                option -> {
                    dialog.closeDialog();
                    DownloadPicker.openDownloadSettings(context);
                }));

        List<OptionItem> qualities = new ArrayList<>();
        for (int quality : DownloadPrefs.QUALITIES) {
            List<Video> todo = downloadable(context, playable, quality);
            long bytes = DownloadOptions.estimateBytes(durations(todo), quality);
            String description = context.getString(R.string.mobile_download_playlist_quality_desc,
                    videoCount(context, todo.size()), DownloadOptions.formatBytes(bytes));
            qualities.add(UiOptionItem.from(qualityLabel(context, quality), description,
                    option -> sheet.quality = quality, quality == sheet.quality));
        }
        dialog.appendRadioCategory(context.getString(R.string.mobile_download_playlist_quality), qualities);

        if (source.canSync()) {
            dialog.appendSingleSwitch(UiOptionItem.from(context.getString(R.string.mobile_download_playlist_sync),
                    context.getString(R.string.mobile_download_playlist_sync_desc),
                    option -> sheet.sync = option.isSelected(), sheet.sync));
        }

        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_playlist_start),
                option -> {
                    dialog.closeDialog();
                    confirmAndStart(context, source, playable, sheet.quality, sheet.sync);
                }));

        int skipped = videos.size() - downloadable(context, playable, sheet.quality).size();
        String subtitle = videoCount(context, videos.size());
        if (skipped > 0) {
            subtitle += MetaSeparator.DOT + context.getString(R.string.mobile_download_playlist_skipped, skipped);
        }
        dialog.showDialog(context.getString(R.string.mobile_download_playlist_title, source.title) + "\n" + subtitle);
    }

    /**
     * The checks before a big batch: the size limit from Settings, mobile data, and free space.
     * Any that applies is listed in one question; none means the batch starts at once.
     */
    private static void confirmAndStart(Context context, PlaylistSource source, List<Video> playable,
                                        int quality, boolean sync) {
        List<Video> todo = downloadable(context, playable, quality);
        if (todo.isEmpty()) {
            if (sync) {
                enableSync(context, source, quality, playable);
            }
            MobileSnackbar.show(context, R.string.mobile_download_playlist_nothing);
            return;
        }
        long bytes = DownloadOptions.estimateBytes(durations(todo), quality);
        String size = DownloadOptions.formatBytes(bytes);

        List<String> reasons = new ArrayList<>();
        if (bytes > DownloadPrefs.getPlaylistAskAboveBytes(context)) {
            reasons.add(context.getString(R.string.mobile_download_playlist_ask_size, size));
        }
        if (isMetered(context) && (todo.size() > METERED_ASK_VIDEOS || bytes > METERED_ASK_BYTES)) {
            reasons.add(context.getString(R.string.mobile_download_playlist_ask_metered));
        }
        long free = freeBytes(context, quality == DownloadOptions.QUALITY_AUDIO);
        if (free >= 0 && bytes > free) {
            reasons.add(context.getString(R.string.mobile_download_playlist_ask_space, DownloadOptions.formatBytes(free)));
        }

        Runnable start = () -> {
            if (sync) {
                enableSync(context, source, quality, playable);
            }
            String playlistId = source.playlistId != null ? source.playlistId : source.title;
            enqueue(context, playlistId, source.title, quality, todo);
            MobileSnackbar.show(context, context.getString(R.string.mobile_download_playlist_started,
                    videoCount(context, todo.size()), size),
                    context.getString(R.string.mobile_download_view), () -> DownloadPicker.openDownloads(context));
        };

        if (reasons.isEmpty()) {
            start.run();
            return;
        }

        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_playlist_anyway),
                option -> {
                    dialog.closeDialog();
                    start.run();
                }));
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.cancel),
                option -> dialog.closeDialog()));
        StringBuilder message = new StringBuilder(context.getString(R.string.mobile_download_playlist_ask_title));
        for (String reason : reasons) {
            message.append('\n').append(reason);
        }
        dialog.showDialog(message.toString());
    }

    private static void enableSync(Context context, PlaylistSource source, int quality, List<Video> playable) {
        if (!source.canSync()) {
            return;
        }
        List<String> ids = new ArrayList<>();
        for (Video video : playable) {
            ids.add(video.videoId);
        }
        PlaylistSync.enable(context, source.playlistId, source.title, quality, ids);
    }

    /**
     * Queues {@code videos} as one batch (one "3 of 37" count and one summary at the end) and
     * makes sure the service runs. Safe from any thread.
     */
    static void enqueue(Context context, String playlistId, String playlistTitle, int quality, List<Video> videos) {
        String batchId = UUID.randomUUID().toString();
        String subtitles = quality == DownloadOptions.QUALITY_AUDIO ? null : DownloadSubtitles.defaultSpec(context);
        List<DownloadItem> items = new ArrayList<>();
        for (Video video : videos) {
            String title = video.getTitle() != null && !video.getTitle().isEmpty() ? video.getTitle() : video.videoId;
            DownloadItem item = DownloadItem.pending(video.videoId, title, video.getAuthor(),
                    thumbnailOf(video), quality, video.getDurationMs());
            item.playlistId = playlistId;
            item.playlistTitle = playlistTitle;
            item.batchId = batchId;
            item.subtitleSpec = subtitles;
            items.add(item);
        }
        DownloadRegistry.instance(context).addAll(items);
        MobileDownloadService.startIfAllowed(context);
    }

    /** Videos that can be downloaded at all: real, finished videos (not live or upcoming). */
    static List<Video> playable(List<Video> videos) {
        List<Video> result = new ArrayList<>();
        for (Video video : videos) {
            if (video != null && video.videoId != null && !video.isLive && !video.isUpcoming) {
                result.add(video);
            }
        }
        return result;
    }

    /** {@link #playable} minus the ones already on the phone (or on their way) at this kind. */
    static List<Video> downloadable(Context context, List<Video> videos, int quality) {
        int kind = quality == DownloadOptions.QUALITY_AUDIO ? DownloadOption.KIND_AUDIO : DownloadOption.KIND_VIDEO;
        DownloadRegistry registry = DownloadRegistry.instance(context);
        List<Video> result = new ArrayList<>();
        for (Video video : playable(videos)) {
            if (!registry.hasCopy(video.videoId, kind)) {
                result.add(video);
            }
        }
        return result;
    }

    private static List<Long> durations(List<Video> videos) {
        List<Long> result = new ArrayList<>();
        for (Video video : videos) {
            result.add(video.getDurationMs());
        }
        return result;
    }

    private static String thumbnailOf(Video video) {
        String image = video.getCardImageUrl();
        return image != null && image.startsWith("http") ? image
                : "https://i.ytimg.com/vi/" + video.videoId + "/hqdefault.jpg";
    }

    static String qualityLabel(Context context, int quality) {
        return quality == DownloadOptions.QUALITY_AUDIO
                ? context.getString(R.string.mobile_download_audio_only) : quality + "p";
    }

    static String videoCount(Context context, int count) {
        return context.getResources().getQuantityString(R.plurals.mobile_download_playlist_videos, count, count);
    }

    private static boolean isMetered(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        return manager != null && manager.isActiveNetworkMetered();
    }

    /** Free bytes where the files go by default, or -1 for a chosen folder (unknown volume). */
    private static long freeBytes(Context context, boolean audio) {
        if (DownloadFolders.get(context, audio) != null) {
            return -1;
        }
        try {
            return new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes();
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
