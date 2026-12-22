package com.newtube.mobile.ui.common;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.util.Consumer;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.WatchedWatchLater;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import java.util.List;

/**
 * NEWTUBE(watched-watch-later): "Remove watched videos now" (Settings › App › Hidden videos, and
 * the button on Watch later's own page): counts the watched videos in Watch later, asks, removes
 * them, and says how many went.
 */
public final class WatchedWatchLaterCleanup {
    private static boolean sRunning;

    private WatchedWatchLaterCleanup() {
    }

    /**
     * @param dialogHost given the confirmation once it shows (Settings dismisses it with the page); may be null
     * @param onRemoved  runs after at least one video went: reload the list on screen; may be null
     */
    public static void start(@NonNull Activity activity, @Nullable Consumer<AlertDialog> dialogHost,
                             @Nullable Runnable onRemoved) {
        if (sRunning) {
            return; // a tap while the list is still being read
        }
        sRunning = true;
        Context app = activity.getApplicationContext();
        WatchedWatchLater watched = WatchedWatchLater.instance(app);
        if (YouTubeSignInService.instance().isSigned()) { // the account's list takes a few requests
            MobileSnackbar.show(app, app.getString(R.string.mobile_watched_watch_later_checking), null, null);
        }
        watched.findWatched(videos -> {
            sRunning = false;
            if (videos.isEmpty()) {
                MobileSnackbar.show(app, app.getString(R.string.mobile_watched_watch_later_none), null, null);
                return;
            }
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            confirm(activity, dialogHost, videos, watched.getCleanUpThreshold(), onRemoved);
        }, error -> {
            sRunning = false;
            MobileSnackbar.show(app, app.getString(R.string.mobile_card_watch_later_error), null, null);
        });
    }

    private static void confirm(Activity activity, @Nullable Consumer<AlertDialog> dialogHost, List<Video> videos,
                                int threshold, @Nullable Runnable onRemoved) {
        Context app = activity.getApplicationContext();
        int count = videos.size();
        String body = threshold >= WatchedWatchLater.TO_THE_END
                ? activity.getString(R.string.mobile_watched_watch_later_confirm_body_end)
                : activity.getString(R.string.mobile_watched_watch_later_confirm_body, threshold);
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity, R.style.MobileAlertDialog)
                .setTitle(activity.getResources().getQuantityString(R.plurals.mobile_watched_watch_later_confirm, count, count))
                .setMessage(body)
                .setPositiveButton(R.string.mobile_watched_watch_later_remove, (d, which) ->
                        WatchedWatchLater.instance(app).remove(videos, removed -> {
                            if (removed < count) {
                                MobileSnackbar.show(app, app.getString(R.string.mobile_watched_watch_later_partial, removed, count), null, null);
                            } else {
                                MobileSnackbar.show(app, app.getResources().getQuantityString(
                                        R.plurals.mobile_watched_watch_later_removed, removed, removed), null, null);
                            }
                            if (removed > 0 && onRemoved != null) {
                                onRemoved.run();
                            }
                        }))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        if (dialogHost != null) {
            dialogHost.accept(dialog);
        }
    }
}
