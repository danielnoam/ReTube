package com.newtube.mobile.update;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.settings.MobileSettingsActivity;

/**
 * Keeps a test build's download alive when the user leaves the app, with its progress and a Cancel
 * button in a notification. As {@link UpdateDownloadService} does for a release (which says why a
 * foreground service is needed); the download itself stays in {@link TestBuilds}.
 */
public class TestBuildDownloadService extends Service {
    private static final String TAG = "TestBuildDownload";
    private static final int PROGRESS_NOTIFICATION_ID = 0x4E5503;
    private static final int FINISHED_NOTIFICATION_ID = 0x4E5504;
    private static final String ACTION_CANCEL = "com.newtube.mobile.update.CANCEL_TEST_BUILD";
    /** The system drops notification updates posted faster than a few per second. */
    private static final long NOTIFY_INTERVAL_MS = 1_000;

    private NotificationManager mNotifications;
    private boolean mForeground;
    private long mLastNotifyMs;

    /** From a tap on the Test builds page (a foreground start). */
    static void start(Context context) {
        clearFinished(context);
        try {
            ContextCompat.startForegroundService(context, new Intent(context, TestBuildDownloadService.class));
        } catch (RuntimeException e) {
            // API 31+ refuses a start from the background; the download still runs while the app is open
            Log.w(TAG, "not started: " + e);
        }
    }

    /** The download ended while its page wasn't on screen: one tap to the installer, or to try again. */
    static void postFinished(Context context, String title, boolean success) {
        NotificationManager notifications = (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
        if (notifications == null) {
            return;
        }
        UpdateDownloadService.createChannel(context, notifications);
        PendingIntent tap = PendingIntent.getActivity(context, FINISHED_NOTIFICATION_ID,
                MobileSettingsActivity.testBuildsIntent(context, success),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        notifications.notify(FINISHED_NOTIFICATION_ID, new NotificationCompat.Builder(context, UpdateDownloadService.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mobile_update)
                .setContentTitle(context.getString(success ? R.string.mobile_settings_test_build_ready
                        : R.string.mobile_settings_test_build_failed))
                .setContentText(title)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build());
    }

    /** The Test builds page is open: the "downloaded" notification has done its job. */
    public static void clearFinished(Context context) {
        NotificationManager notifications = (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
        if (notifications != null) {
            notifications.cancel(FINISHED_NOTIFICATION_ID);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mNotifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        UpdateDownloadService.createChannel(this, mNotifications);
        TestBuilds.setServiceListener(this::onDownloadChanged);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        // Every start must reach startForeground() promptly, the Cancel action included (API 26+)
        promote(buildProgressNotification());
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            TestBuilds.cancelDownload();
        }
        stopIfDone();
        return START_NOT_STICKY;
    }

    private void onDownloadChanged() {
        if (stopIfDone()) {
            return;
        }
        long nowMs = SystemClock.elapsedRealtime();
        if (mForeground && nowMs - mLastNotifyMs >= NOTIFY_INTERVAL_MS) {
            mLastNotifyMs = nowMs;
            mNotifications.notify(PROGRESS_NOTIFICATION_ID, buildProgressNotification());
        }
    }

    private boolean stopIfDone() {
        if (TestBuilds.dlState() == TestBuilds.Dl.DOWNLOADING) {
            return false;
        }
        leaveForeground();
        return true;
    }

    /** Android 15+: the daily dataSync budget ran out (see UpdateDownloadService). */
    @Override
    public void onTimeout(int startId, int fgsType) {
        Log.w(TAG, "foreground time budget used up");
        leaveForeground();
    }

    private void leaveForeground() {
        if (mForeground) {
            mForeground = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        TestBuilds.setServiceListener(null);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void promote(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(PROGRESS_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(PROGRESS_NOTIFICATION_ID, notification);
            }
            mForeground = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "foreground promotion refused: " + e);
        }
    }

    private Notification buildProgressNotification() {
        boolean sized = TestBuilds.dlTotal() > 0;
        int percent = TestBuilds.percent(TestBuilds.dlBytes(), TestBuilds.dlTotal());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        Intent cancel = new Intent(this, TestBuildDownloadService.class).setAction(ACTION_CANCEL);
        PendingIntent cancelIntent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? PendingIntent.getForegroundService(this, 0, cancel, flags)
                : PendingIntent.getService(this, 0, cancel, flags);
        PendingIntent open = PendingIntent.getActivity(this, PROGRESS_NOTIFICATION_ID,
                MobileSettingsActivity.testBuildsIntent(this, false), flags);
        return new NotificationCompat.Builder(this, UpdateDownloadService.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mobile_update)
                .setContentTitle(TestBuilds.dlTitle())
                .setContentText(TestBuilds.downloadingText(this))
                .setProgress(100, percent, !sized)
                .setContentIntent(open)
                .addAction(0, getString(R.string.mobile_update_cancel), cancelIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .build();
    }
}
