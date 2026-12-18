package com.newtube.mobile.summary;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Summaries already made, so opening one again is instant and costs nothing. One small file per
 * video, kind and language, in the app's cache folder (never backed up, and Android may clear it
 * when space runs out). At most {@link #MAX_ENTRIES}; the least recently used go first.
 */
public final class SummaryCache {
    static final int MAX_ENTRIES = 200;
    private static final String DIR = "ai_summaries";

    private SummaryCache() {
    }

    private static File dir(Context context) {
        return new File(context.getApplicationContext().getCacheDir(), DIR);
    }

    static String fileName(String videoId, int mode, String language) {
        return (videoId + "_" + mode + "_" + (language.isEmpty() ? "app" : language))
                .replaceAll("[^A-Za-z0-9_-]", "_") + ".json";
    }

    @Nullable
    static synchronized SummaryResult get(Context context, String videoId, int mode, String language) {
        File file = new File(dir(context), fileName(videoId, mode, language));
        if (!file.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) Math.min(file.length(), 1_000_000)];
            int read = 0;
            int n;
            while (read < bytes.length && (n = in.read(bytes, read, bytes.length - read)) > 0) {
                read += n;
            }
            SummaryResult result = SummaryResult.fromJson(new String(bytes, 0, read, StandardCharsets.UTF_8));
            if (result != null) {
                file.setLastModified(System.currentTimeMillis()); // recently used
            }
            return result;
        } catch (IOException e) {
            return null;
        }
    }

    static synchronized void put(Context context, String videoId, int mode, String language, SummaryResult result) {
        File dir = dir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        File file = new File(dir, fileName(videoId, mode, language));
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(result.toJson().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            file.delete();
            return;
        }
        trim(dir);
    }

    private static void trim(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_ENTRIES) {
            return;
        }
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - MAX_ENTRIES; i++) {
            files[i].delete();
        }
    }

    public static synchronized int count(Context context) {
        File[] files = dir(context).listFiles();
        return files != null ? files.length : 0;
    }

    public static synchronized long sizeBytes(Context context) {
        File[] files = dir(context).listFiles();
        long total = 0;
        if (files != null) {
            for (File file : files) {
                total += file.length();
            }
        }
        return total;
    }

    public static synchronized void clear(Context context) {
        File[] files = dir(context).listFiles();
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
    }
}
