package com.newtube.mobile.subgen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.downloads.DownloadSubgen;
import com.newtube.mobile.downloads.TranscriptionAudio;
import com.newtube.mobile.player.MediaHttpClient;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Runs the current {@link SubgenJobs.Job} in the foreground: downloads whatever the language
 * still needs (engine, VAD, model; each file pinned and checked by {@link SecureDownloader}),
 * fetches the video's audio (or reads it from a finished download), transcribes it on the phone
 * and saves the subtitles; a download's job also writes them next to the downloaded file, and the
 * next queued download job follows. Same shape as
 * {@code MobileDownloadService}: a progress notification with Cancel and a partial wake lock.
 *
 * <p>The audio is deleted when the job ends, whatever the outcome. Nothing but the pinned files
 * is downloaded, and nothing is uploaded.
 */
public final class SubtitleGenService extends Service {
    private static final String TAG = "SubtitleGen";
    private static final String CHANNEL_ID = "retube_subgen";
    private static final int NOTIFICATION_ID = 0x4E54_0020;
    private static final int DONE_NOTIFICATION_ID = 0x4E54_0021;
    private static final String ACTION_START = "com.newtube.mobile.subgen.START";
    private static final String ACTION_CANCEL = "com.newtube.mobile.subgen.CANCEL";

    private final ExecutorService mWorker = Executors.newSingleThreadExecutor(r -> new Thread(r, "retube-subgen"));
    private NotificationManager mNotifications;
    @Nullable private PowerManager.WakeLock mWakeLock;
    private volatile boolean mRunning;
    private long mLastNotifyMs;

    static void start(Context context) {
        ContextCompat.startForegroundService(context,
                new Intent(context, SubtitleGenService.class).setAction(ACTION_START));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mNotifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        createChannel();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        SubgenJobs.Job job = SubgenJobs.current();
        promote(buildProgressNotification(job));
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            SubgenJobs.cancel();
            if (!mRunning) {
                stopSelfCleanly();
            }
            return START_NOT_STICKY;
        }
        if (!mRunning && job != null && job.isActive()) {
            mRunning = true;
            acquireWakeLock();
            mWorker.execute(() -> run(job));
        } else if (!mRunning) {
            stopSelfCleanly();
        }
        return START_NOT_STICKY;
    }

    // ---------------------------------------------------------------------------------------------
    // The job
    // ---------------------------------------------------------------------------------------------

    private void run(SubgenJobs.Job job) {
        File audio = new File(SttStorage.workDir(this), SubgenJobs.safe(job.videoId) + ".m4a");
        try {
            download(job);
            AudioDecoder.Source source;
            if (job.localUri != null) {
                source = AudioDecoder.Source.of(this, Uri.parse(job.localUri));
            } else {
                fetchAudio(job, audio);
                source = AudioDecoder.Source.of(audio);
            }
            transcribe(job, source);
            SubgenJobs.save(this, job.videoId, job.model.language, job.cues(), false);
            if (job.downloadItemId != null) {
                DownloadSubgen.attach(this, job.downloadItemId, job.model.language, SubCue.toSrt(job.cues()));
            }
            job.phase = SubgenJobs.Phase.DONE;
            job.progress = 1;
            job.remainingMs = 0;
            postDoneNotification(job);
        } catch (SecureDownloader.CancelledException | TranscriptionAudio.CancelledException
                 | AudioDecoder.StoppedException e) {
            savePartial(job);
            job.phase = SubgenJobs.Phase.CANCELLED;
        } catch (SecureDownloader.IntegrityException e) {
            Log.w(TAG, "integrity check failed: " + e.getMessage());
            fail(job, getString(R.string.subgen_error_integrity));
        } catch (IOException e) {
            Log.w(TAG, "job failed: " + e);
            savePartial(job);
            fail(job, e instanceof MeteredException ? e.getMessage()
                    : getString(e instanceof EngineException ? R.string.subgen_error_engine
                    : R.string.subgen_error_generic));
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            Log.e(TAG, "job crashed", e);
            savePartial(job);
            fail(job, getString(R.string.subgen_error_engine));
        } finally {
            SttStorage.deleteTree(SttStorage.workDir(this));
            SubgenJobs.notifyChanged();
            NetPath.log("subgen end video=" + job.videoId + " lang=" + job.model.language
                    + " phase=" + job.phase + " cues=" + job.cueCount()
                    + (job.downloadItemId != null ? " download=1" : ""));
            if (job.downloadItemId != null && job.phase == SubgenJobs.Phase.FAILED) {
                postFailedNotification(job);
            }
            SubgenJobs.Job next = SubgenJobs.takeNext();
            if (next != null) {
                SubgenJobs.notifyChanged();
                if (mNotifications != null) {
                    mNotifications.notify(NOTIFICATION_ID, buildProgressNotification(next));
                }
                mWorker.execute(() -> run(next));
            } else {
                mRunning = false;
                releaseWakeLock();
                stopSelfCleanly();
            }
        }
    }

    private void download(SubgenJobs.Job job) throws IOException {
        List<Pending> pending = new ArrayList<>();
        File engineDir = SttStorage.engineDir(this);
        for (SttCatalog.FileSpec spec : SttCatalog.engineFiles(SttStorage.abi())) {
            addIfMissing(pending, spec, engineDir);
        }
        addIfMissing(pending, SttCatalog.VAD, SttStorage.vadDir(this));
        File modelDir = SttStorage.modelDir(this, job.model);
        for (SttCatalog.FileSpec spec : job.model.files) {
            addIfMissing(pending, spec, modelDir);
        }
        if (pending.isEmpty()) {
            return;
        }
        if (SubgenPrefs.isWifiOnly(this) && isMetered()) {
            throw new MeteredException();
        }

        job.phase = SubgenJobs.Phase.DOWNLOADING;
        long total = 0;
        for (Pending p : pending) {
            total += p.spec.downloadBytes();
        }
        SecureDownloader downloader = new SecureDownloader(MediaHttpClient.create(OkHttpManager.instance().getClient())
                .newBuilder().readTimeout(30, TimeUnit.SECONDS).build());
        long done = 0;
        for (Pending p : pending) {
            final long before = done;
            final long all = total;
            NetPath.log("subgen download file=" + p.spec.name + " bytes=" + p.spec.downloadBytes());
            downloader.fetch(p.spec, p.dir, bytes -> {
                job.progress = (before + bytes) / (float) all;
                tick(job);
                return !job.cancelRequested;
            });
            done += p.spec.downloadBytes();
        }
    }

    private void fetchAudio(SubgenJobs.Job job, File audio) throws IOException {
        job.phase = SubgenJobs.Phase.FETCHING_AUDIO;
        job.progress = -1;
        SubgenJobs.notifyChanged();
        File dir = audio.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        TranscriptionAudio.fetch(job.videoId, audio, (done, total) -> {
            job.progress = total > 0 ? done / (float) total : -1;
            tick(job);
            return !job.cancelRequested;
        });
    }

    private void transcribe(SubgenJobs.Job job, AudioDecoder.Source audio) throws IOException {
        job.phase = SubgenJobs.Phase.TRANSCRIBING;
        job.progress = 0;
        SubgenJobs.notifyChanged();
        long durationMs = AudioDecoder.durationMs(audio);
        long startedAt = SystemClock.elapsedRealtime();

        Transcriber transcriber;
        try {
            transcriber = Transcriber.create(this, job.model, cues -> {
                job.addCues(cues);
                SubgenJobs.notifyChanged();
            });
        } catch (IOException | RuntimeException | UnsatisfiedLinkError e) {
            throw new EngineException(e);
        }
        try {
            AudioDecoder.decode(audio, (samples, positionMs) -> {
                transcriber.accept(samples);
                if (durationMs > 0) {
                    float p = Math.min(1f, positionMs / (float) durationMs);
                    job.progress = p;
                    long elapsed = SystemClock.elapsedRealtime() - startedAt;
                    job.remainingMs = p > 0.02f ? (long) (elapsed * (1 - p) / p) : -1;
                }
                tick(job);
                return !job.cancelRequested;
            });
            transcriber.finish();
        } finally {
            transcriber.close();
        }
    }

    private void savePartial(SubgenJobs.Job job) {
        List<SubCue> cues = job.cues();
        if (cues.isEmpty()) {
            return;
        }
        try {
            SubgenJobs.save(this, job.videoId, job.model.language, cues, true);
        } catch (IOException e) {
            Log.w(TAG, "partial save failed: " + e);
        }
    }

    private void fail(SubgenJobs.Job job, String message) {
        job.error = message;
        job.phase = SubgenJobs.Phase.FAILED;
    }

    private void tick(SubgenJobs.Job job) {
        long now = SystemClock.elapsedRealtime();
        if (now - mLastNotifyMs >= 500) {
            mLastNotifyMs = now;
            SubgenJobs.notifyChanged();
            if (mNotifications != null) {
                mNotifications.notify(NOTIFICATION_ID, buildProgressNotification(job));
            }
        }
    }

    private boolean isMetered() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        return cm == null || cm.isActiveNetworkMetered();
    }

    private static void addIfMissing(List<Pending> pending, SttCatalog.FileSpec spec, File dir) {
        if (!SecureDownloader.matches(new File(dir, spec.name), spec)) {
            pending.add(new Pending(spec, dir));
        }
    }

    private static final class Pending {
        final SttCatalog.FileSpec spec;
        final File dir;

        Pending(SttCatalog.FileSpec spec, File dir) {
            this.spec = spec;
            this.dir = dir;
        }
    }

    /** The engine or model couldn't start (wrong library, too little memory). */
    static final class EngineException extends IOException {
        EngineException(Throwable cause) {
            super("engine failed: " + cause, cause);
        }
    }

    /** "Wi-Fi only" is on and the network is metered. */
    final class MeteredException extends IOException {
        MeteredException() {
            super(getString(R.string.subgen_error_wifi));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Notifications and locks
    // ---------------------------------------------------------------------------------------------

    private void promote(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= 35) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "foreground promotion refused: " + e);
        }
    }

    private void stopSelfCleanly() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private Notification buildProgressNotification(@Nullable SubgenJobs.Job job) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_player_cc)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentTitle(getString(R.string.subgen_notification_title));
        if (job == null) {
            return builder.setProgress(0, 0, true).build();
        }
        builder.setContentText(SubgenText.phase(this, job));
        if (!job.title.isEmpty()) {
            builder.setSubText(job.title);
        }
        if (job.progress >= 0) {
            builder.setProgress(1000, Math.round(job.progress * 1000), false);
        } else {
            builder.setProgress(0, 0, true);
        }
        builder.addAction(R.drawable.ic_sheet_close, getString(R.string.cancel), cancelIntent());
        return builder.build();
    }

    private void postDoneNotification(SubgenJobs.Job job) {
        if (mNotifications == null) {
            return;
        }
        mNotifications.notify(DONE_NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_player_cc)
                .setContentTitle(getString(R.string.subgen_notification_done))
                .setContentText(job.title)
                .setAutoCancel(true)
                .setSilent(true)
                .build());
    }

    /** A download's job runs unwatched, so its failure is said in a notification. */
    private void postFailedNotification(SubgenJobs.Job job) {
        if (mNotifications == null) {
            return;
        }
        mNotifications.notify(DONE_NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_player_cc)
                .setContentTitle(getString(R.string.subgen_notification_failed))
                .setContentText(job.title)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(job.title + "\n"
                        + (job.error != null ? job.error : getString(R.string.subgen_error_generic))))
                .setAutoCancel(true)
                .setSilent(true)
                .build());
    }

    private PendingIntent cancelIntent() {
        Intent intent = new Intent(this, SubtitleGenService.class).setAction(ACTION_CANCEL);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? PendingIntent.getForegroundService(this, 1, intent, flags)
                : PendingIntent.getService(this, 1, intent, flags);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mNotifications != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.subgen_channel_name), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            mNotifications.createNotificationChannel(channel);
        }
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && mWakeLock == null) {
                mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReTube:subgen");
                mWakeLock.setReferenceCounted(false);
                mWakeLock.acquire(6 * 60 * 60 * 1000L);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "wake lock unavailable: " + e);
        }
    }

    private void releaseWakeLock() {
        try {
            if (mWakeLock != null && mWakeLock.isHeld()) {
                mWakeLock.release();
            }
        } catch (RuntimeException ignored) {
        }
        mWakeLock = null;
    }

    @Override
    public void onDestroy() {
        SubgenJobs.cancel();
        releaseWakeLock();
        mWorker.shutdown();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
