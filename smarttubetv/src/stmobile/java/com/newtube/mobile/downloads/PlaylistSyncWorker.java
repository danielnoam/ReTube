package com.newtube.mobile.downloads;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/**
 * The daily check of the playlists kept in sync ({@link PlaylistSync}), on an unmetered network
 * only. It queues the new videos; the download service fetches them. Where Android doesn't let a
 * background job start the service (Android 12+ while the app is in the background), the videos
 * wait in Downloads as queued and a notification says so; they start when the app is opened.
 */
public final class PlaylistSyncWorker extends Worker {
    private static final String WORK_NAME = "retube_playlist_sync";

    public PlaylistSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    static void schedule(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(PlaylistSyncWorker.class, 1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .build();
        WorkManager.getInstance(context.getApplicationContext())
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request);
    }

    static void cancel(Context context) {
        WorkManager.getInstance(context.getApplicationContext()).cancelUniqueWork(WORK_NAME);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        if (PlaylistSync.entries(context).isEmpty()) {
            cancel(context);
            return Result.success();
        }
        int queued = PlaylistSync.syncAll(context);
        if (queued > 0 && !MobileDownloadService.startIfAllowed(context)) {
            MobileDownloadService.postWaitingNotification(context, queued);
        }
        return Result.success();
    }
}
