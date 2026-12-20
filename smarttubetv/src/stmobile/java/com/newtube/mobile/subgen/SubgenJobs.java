package com.newtube.mobile.subgen;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The one generation job that can run at a time (downloads' jobs queue behind it), and the
 * subtitles earlier jobs saved.
 *
 * <p>The job's state is read by the player (to show lines as they are made) and the captions
 * sheet (progress); listeners are called on the main thread. Saved subtitles are SubRip files,
 * {@code stt/subs/<video>.<language>.srt}; a job stopped halfway saves what it had, with a
 * {@code .partial} marker beside it.
 */
public final class SubgenJobs {
    public enum Phase { QUEUED, DOWNLOADING, FETCHING_AUDIO, TRANSCRIBING, DONE, FAILED, CANCELLED }

    public interface Listener {
        @MainThread
        void onJobChanged(Job job);
    }

    /** A job's live state. Fields are written by the worker, read anywhere. */
    public static final class Job {
        public final String videoId;
        public final String title;
        public final SttCatalog.Model model;
        public volatile Phase phase = Phase.QUEUED;
        /** 0..1 within the current phase, or -1 when unknown. */
        public volatile float progress = -1;
        /** Estimated ms left, or -1. */
        public volatile long remainingMs = -1;
        /** Short user-facing reason when {@link Phase#FAILED}. */
        @Nullable public volatile String error;
        /** A finished download the subtitles are made for and written next to; null from the player. */
        @Nullable public final String downloadItemId;
        /** That download's file: the audio is read from it, not fetched again. */
        @Nullable final String localUri;
        volatile boolean cancelRequested;
        private final List<SubCue> mCues = new ArrayList<>();

        Job(String videoId, String title, SttCatalog.Model model) {
            this(videoId, title, model, null, null);
        }

        Job(String videoId, String title, SttCatalog.Model model, @Nullable String downloadItemId,
            @Nullable String localUri) {
            this.videoId = videoId;
            this.title = title;
            this.model = model;
            this.downloadItemId = downloadItemId;
            this.localUri = localUri;
        }

        public boolean isActive() {
            return phase == Phase.QUEUED || phase == Phase.DOWNLOADING
                    || phase == Phase.FETCHING_AUDIO || phase == Phase.TRANSCRIBING;
        }

        /** A copy of the lines made so far, in time order. */
        public List<SubCue> cues() {
            synchronized (mCues) {
                return new ArrayList<>(mCues);
            }
        }

        void addCues(List<SubCue> cues) {
            synchronized (mCues) {
                mCues.addAll(cues);
            }
        }

        int cueCount() {
            synchronized (mCues) {
                return mCues.size();
            }
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Listener> sListeners = new CopyOnWriteArrayList<>();
    @Nullable private static volatile Job sCurrent;
    /** Download jobs waiting for the running one (in memory: a restart drops them). */
    private static final ArrayDeque<Job> sQueue = new ArrayDeque<>();

    private SubgenJobs() {
    }

    @Nullable
    public static Job current() {
        return sCurrent;
    }

    /** The running (or just finished) job for this video, or null. */
    @Nullable
    public static Job forVideo(@Nullable String videoId) {
        Job job = sCurrent;
        return job != null && job.videoId.equals(videoId) ? job : null;
    }

    public static boolean isBusy() {
        Job job = sCurrent;
        return job != null && job.isActive();
    }

    /** Starts a job (and the service that runs it). False when another job is running. */
    public static boolean start(Context context, String videoId, String title, SttCatalog.Model model) {
        synchronized (SubgenJobs.class) {
            if (isBusy()) {
                return false;
            }
            sCurrent = new Job(videoId, title != null ? title : "", model);
        }
        notifyChanged();
        SubtitleGenService.start(context);
        return true;
    }

    /**
     * Makes subtitles for a finished download, after the running job and those queued before it.
     * The audio comes from the downloaded file at {@code localUri}.
     */
    public static void enqueueForDownload(Context context, String videoId, String title, SttCatalog.Model model,
                                          String downloadItemId, String localUri) {
        Job job = new Job(videoId, title != null ? title : "", model, downloadItemId, localUri);
        synchronized (SubgenJobs.class) {
            for (Job queued : sQueue) {
                if (downloadItemId.equals(queued.downloadItemId)) {
                    return;
                }
            }
            if (isBusy()) {
                sQueue.add(job);
                return;
            }
            sCurrent = job;
        }
        notifyChanged();
        SubtitleGenService.start(context);
    }

    /** The next queued job, now current; null when none waits. Called by the service as a job ends. */
    @Nullable
    static Job takeNext() {
        synchronized (SubgenJobs.class) {
            Job next = sQueue.poll();
            if (next != null) {
                sCurrent = next;
            }
            return next;
        }
    }

    public static void cancel() {
        Job job = sCurrent;
        if (job != null && job.isActive()) {
            job.cancelRequested = true;
        }
    }

    public static void addListener(Listener listener) {
        sListeners.add(listener);
    }

    public static void removeListener(Listener listener) {
        sListeners.remove(listener);
    }

    static void notifyChanged() {
        Job job = sCurrent;
        if (job == null) {
            return;
        }
        MAIN.post(() -> {
            for (Listener listener : sListeners) {
                listener.onJobChanged(job);
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Saved subtitles
    // ---------------------------------------------------------------------------------------------

    /** Languages with saved generated subtitles for this video. */
    @NonNull
    public static List<String> savedLanguages(Context context, @Nullable String videoId) {
        if (videoId == null) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String language : SttCatalog.languages()) {
            if (srtFile(context, videoId, language).isFile()) {
                result.add(language);
            }
        }
        return result;
    }

    public static boolean isPartial(Context context, String videoId, String language) {
        return partialMarker(context, videoId, language).exists();
    }

    @NonNull
    public static List<SubCue> load(Context context, String videoId, String language) {
        File file = srtFile(context, videoId, language);
        if (!file.isFile()) {
            return Collections.emptyList();
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            return SubCue.parseSrt(new String(bytes, 0, read, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    static void save(Context context, String videoId, String language, List<SubCue> cues, boolean partial)
            throws IOException {
        File dir = SttStorage.subsDir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        File target = srtFile(context, videoId, language);
        File tmp = new File(dir, target.getName() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(SubCue.toSrt(cues).getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(target)) {
            SecureDownloader.deleteQuietly(tmp);
            throw new IOException("cannot save subtitles");
        }
        File marker = partialMarker(context, videoId, language);
        if (partial) {
            //noinspection ResultOfMethodCallIgnored
            marker.createNewFile();
        } else {
            SecureDownloader.deleteQuietly(marker);
        }
    }

    static File srtFile(Context context, String videoId, String language) {
        return new File(SttStorage.subsDir(context), safe(videoId) + "." + language + ".srt");
    }

    private static File partialMarker(Context context, String videoId, String language) {
        return new File(SttStorage.subsDir(context), safe(videoId) + "." + language + ".partial");
    }

    /** Video ids are [A-Za-z0-9_-]; anything else never reaches a file name. */
    static String safe(String videoId) {
        return videoId.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
