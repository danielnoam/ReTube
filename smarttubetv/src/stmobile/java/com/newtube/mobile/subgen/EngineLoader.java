package com.newtube.mobile.subgen;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.LibraryLoader;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Loads the downloaded speech engine into the process, once.
 *
 * <p>Every load re-checks each library's size and SHA-256 against {@link SttCatalog} first, not
 * only the download: a file changed on the phone after it was checked is deleted, never loaded.
 * Native code can't be unloaded, so after a successful load the check isn't repeated in this
 * process.
 */
final class EngineLoader {
    private static final String TAG = "SttEngine";
    private static volatile boolean sLoaded;

    private EngineLoader() {
    }

    static synchronized void load(Context context) throws IOException {
        if (sLoaded) {
            return;
        }
        List<SttCatalog.FileSpec> files = SttCatalog.engineFiles(SttStorage.abi());
        if (files.isEmpty()) {
            throw new IOException("engine not available for " + SttStorage.abi());
        }
        File dir = SttStorage.engineDir(context);
        for (SttCatalog.FileSpec spec : files) {
            File lib = new File(dir, spec.name);
            if (!SecureDownloader.matches(lib, spec)) {
                SecureDownloader.deleteQuietly(lib);
                throw new SecureDownloader.IntegrityException("engine file failed its check: " + spec.name);
            }
        }
        try {
            for (SttCatalog.FileSpec spec : files) {
                System.load(new File(dir, spec.name).getAbsolutePath());
            }
        } catch (UnsatisfiedLinkError | SecurityException e) {
            Log.e(TAG, "engine load failed", e);
            throw new IOException("engine load failed: " + e.getMessage(), e);
        }
        LibraryLoader.markLoaded();
        sLoaded = true;
        Log.i(TAG, "engine " + SttCatalog.ENGINE_VERSION + " loaded for " + SttStorage.abi());
    }
}
