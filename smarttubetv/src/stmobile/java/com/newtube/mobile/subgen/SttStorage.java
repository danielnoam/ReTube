package com.newtube.mobile.subgen;

import android.content.Context;
import android.os.Build;
import android.os.Process;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.List;

/**
 * Where generated subtitles keep their files, all under {@code getNoBackupFilesDir()/stt}: the
 * engine and models are large and can be downloaded again, so they never go into a backup or a
 * device transfer, and the system doesn't clear them like a cache.
 *
 * <pre>
 *   stt/engine/2.0.4/arm64-v8a/libsherpa-onnx-jni.so
 *   stt/vad/silero_vad.onnx
 *   stt/models/&lt;model id&gt;/...
 *   stt/subs/&lt;video id&gt;.&lt;language&gt;.srt
 *   stt/work/   (audio being transcribed; emptied after each job)
 * </pre>
 */
public final class SttStorage {
    private SttStorage() {
    }

    static File root(Context context) {
        return new File(context.getApplicationContext().getNoBackupFilesDir(), "stt");
    }

    static File engineDir(Context context) {
        return new File(new File(new File(root(context), "engine"), SttCatalog.ENGINE_VERSION), String.valueOf(abi()));
    }

    static File vadDir(Context context) {
        return new File(root(context), "vad");
    }

    static File modelDir(Context context, SttCatalog.Model model) {
        return new File(new File(root(context), "models"), model.id);
    }

    static File subsDir(Context context) {
        return new File(root(context), "subs");
    }

    static File workDir(Context context) {
        return new File(root(context), "work");
    }

    /** The ABI this process runs as (a 64-bit phone can run the 32-bit APK). */
    @Nullable
    public static String abi() {
        boolean is64 = Build.VERSION.SDK_INT >= 23 && Process.is64Bit();
        for (String abi : Build.SUPPORTED_ABIS) {
            boolean abi64 = abi.contains("64");
            if (abi64 == is64) {
                return abi;
            }
        }
        return null;
    }

    public static boolean isEngineSupported() {
        return !SttCatalog.engineFiles(abi()).isEmpty();
    }

    public static boolean isEngineInstalled(Context context) {
        return allPresent(engineDir(context), SttCatalog.engineFiles(abi()))
                && new File(vadDir(context), SttCatalog.VAD.name).isFile();
    }

    public static boolean isModelInstalled(Context context, SttCatalog.Model model) {
        return allPresent(modelDir(context, model), model.files);
    }

    /** Bytes still to download before {@code model} can run (engine and VAD included). */
    public static long missingBytes(Context context, SttCatalog.Model model) {
        long total = 0;
        File engineDir = engineDir(context);
        for (SttCatalog.FileSpec file : SttCatalog.engineFiles(abi())) {
            if (!new File(engineDir, file.name).isFile()) {
                total += file.downloadBytes();
            }
        }
        if (!new File(vadDir(context), SttCatalog.VAD.name).isFile()) {
            total += SttCatalog.VAD.downloadBytes();
        }
        File modelDir = modelDir(context, model);
        for (SttCatalog.FileSpec file : model.files) {
            if (!new File(modelDir, file.name).isFile()) {
                total += file.downloadBytes();
            }
        }
        return total;
    }

    /** Bytes the engine and VAD use on disk (0 when not installed). */
    public static long engineDiskBytes(Context context) {
        return sizeOf(new File(root(context), "engine")) + sizeOf(vadDir(context));
    }

    public static long modelDiskBytes(Context context, SttCatalog.Model model) {
        return sizeOf(modelDir(context, model));
    }

    public static long subsDiskBytes(Context context) {
        return sizeOf(subsDir(context));
    }

    public static void deleteModel(Context context, SttCatalog.Model model) {
        deleteTree(modelDir(context, model));
    }

    public static void deleteSubs(Context context) {
        deleteTree(subsDir(context));
    }

    /** Everything: engine, VAD, models, saved subtitles. The app is back to before first use. */
    public static void deleteAll(Context context) {
        deleteTree(root(context));
    }

    private static boolean allPresent(File dir, List<SttCatalog.FileSpec> files) {
        if (files.isEmpty()) {
            return false;
        }
        for (SttCatalog.FileSpec file : files) {
            File f = new File(dir, file.name);
            if (!f.isFile() || f.length() != file.size) {
                return false;
            }
        }
        return true;
    }

    static long sizeOf(File file) {
        if (file.isFile()) {
            return file.length();
        }
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += sizeOf(child);
            }
        }
        return total;
    }

    static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        SecureDownloader.deleteQuietly(file);
    }
}
