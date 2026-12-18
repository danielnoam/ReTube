// Copyright 2024 Xiaomi Corporation
// ReTube: replaced. The upstream loader (with LibraryUtils) unpacks the library from a jar or
// loads it by name with java.nio.file, which needs Android 8. ReTube downloads the library on
// first use and loads it itself after checking its SHA-256 (com.newtube.mobile.subgen.EngineLoader),
// so this only refuses to run when that has not happened.

package com.k2fsa.sherpa.onnx;

public class LibraryLoader {
    private static volatile boolean isLoaded = false;

    /** Called by EngineLoader once the checked library is loaded. */
    public static void markLoaded() {
        isLoaded = true;
    }

    static void maybeLoad() {
        if (!isLoaded) {
            throw new IllegalStateException("sherpa-onnx engine is not loaded");
        }
    }
}
