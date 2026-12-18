package com.newtube.mobile.subgen;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Everything generated subtitles can download, pinned: each file's address names one exact
 * revision (a Hugging Face commit or a GitHub release tag, never "main" or "latest"), and its
 * size and SHA-256 are fixed here. {@link SecureDownloader} refuses any byte that doesn't match,
 * and {@link EngineLoader} checks the engine again before every load.
 *
 * <p>Nothing here ships in the APK: the engine and a model are fetched the first time someone
 * asks for subtitles in that language.
 *
 * <p>To change a model or the engine: download it, check what it is (licence, publisher), and
 * update the revision, size and SHA-256 together. The engine must stay the same sherpa-onnx
 * release as the Java classes in {@code com.k2fsa.sherpa.onnx} (see their README).
 */
public final class SttCatalog {
    private SttCatalog() {
    }

    /** One file to fetch. {@code rangeStart}/{@code rangeLength} cut it out of a bigger archive. */
    public static final class FileSpec {
        public final String name;
        public final String url;
        public final long size;
        public final String sha256;
        /** Byte offset of a raw-deflate member inside {@link #url}, or -1 for a whole file. */
        public final long rangeStart;
        /** Compressed length of that member. */
        public final long rangeLength;

        FileSpec(String name, String url, long size, String sha256) {
            this(name, url, size, sha256, -1, 0);
        }

        FileSpec(String name, String url, long size, String sha256, long rangeStart, long rangeLength) {
            this.name = name;
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
            this.rangeStart = rangeStart;
            this.rangeLength = rangeLength;
        }

        /** Bytes that actually cross the network. */
        public long downloadBytes() {
            return rangeStart >= 0 ? rangeLength : size;
        }
    }

    /** How a model is run. */
    public enum Kind {
        /** Whisper encoder/decoder: one VAD segment (up to 30 s) at a time, with punctuation. */
        WHISPER,
        /** Streaming Zipformer transducer, fed one VAD segment at a time. */
        ZIPFORMER_STREAMING
    }

    public static final class Model {
        public final String id;
        /** ISO 639-1 code of the language it transcribes. */
        public final String language;
        public final String name;
        public final Kind kind;
        public final String publisher;
        public final String licence;
        public final String pageUrl;
        /**
         * Audio seconds handled per second of work, for the dialog's estimate. Measured on a
         * 4-core desktop with the app's own Transcriber (Whisper base.en 6x, Hebrew Zipformer
         * 14-20x, 2 threads) and halved or more for a mid-range phone: a guess until measured there.
         */
        public final float speedFactor;
        public final List<FileSpec> files;

        Model(String id, String language, String name, Kind kind, String publisher, String licence,
              String pageUrl, float speedFactor, FileSpec... files) {
            this.id = id;
            this.language = language;
            this.name = name;
            this.kind = kind;
            this.publisher = publisher;
            this.licence = licence;
            this.pageUrl = pageUrl;
            this.speedFactor = speedFactor;
            this.files = Collections.unmodifiableList(Arrays.asList(files));
        }

        public long downloadBytes() {
            return totalDownload(files);
        }

        @Nullable
        public FileSpec file(String name) {
            for (FileSpec file : files) {
                if (file.name.equals(name)) {
                    return file;
                }
            }
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Engine: sherpa-onnx v2.0.4, the build with ONNX Runtime linked in (one file per ABI).
    // Each ABI's library is a deflated member of the release's AAR; only that member's bytes are
    // fetched (HTTP Range), inflated and checked.
    // ---------------------------------------------------------------------------------------------

    public static final String ENGINE_VERSION = "2.0.4";
    static final String ENGINE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar";
    /** SHA-256 of the whole AAR, for the record (the app never fetches it whole). */
    static final String ENGINE_AAR_SHA256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087";

    /** The engine files for one ABI, in load order; empty when the ABI isn't supported. */
    @NonNull
    public static List<FileSpec> engineFiles(@Nullable String abi) {
        if (abi == null) {
            return Collections.emptyList();
        }
        switch (abi) {
            case "arm64-v8a":
                return Collections.singletonList(new FileSpec("libsherpa-onnx-jni.so", ENGINE_URL, 26_528_000L,
                        "98d8000a40d5593fe0d1d9f513d6ef383c10a912a000a2158fd0869058d981bd", 245_923L, 9_816_132L));
            case "armeabi-v7a":
                return Collections.singletonList(new FileSpec("libsherpa-onnx-jni.so", ENGINE_URL, 18_062_344L,
                        "b0a7362fcb2b2f79a039ec2a772d15de560ba164012d9a550352864b3e1cea5f", 10_062_170L, 8_834_738L));
            case "x86_64":
                return Collections.singletonList(new FileSpec("libsherpa-onnx-jni.so", ENGINE_URL, 29_830_352L,
                        "65f8f33f2631888a35a740fed1fb7f1ef561eca5e40288d0fcc799f77be91a61", 31_172_020L, 10_903_405L));
            case "x86":
                // The x86 build keeps ONNX Runtime separate: load it first.
                return Collections.unmodifiableList(Arrays.asList(
                        new FileSpec("libonnxruntime.so", ENGINE_URL, 26_491_148L,
                                "fcb6cd80415f7951e58fdd8158a238946dce3710d5fee492b67174d5131f9eee", 18_897_003L, 9_197_809L),
                        new FileSpec("libsherpa-onnx-jni.so", ENGINE_URL, 7_930_140L,
                                "139e494f116d65b691d628c6a618c2f531caffe74dddd70693d0bfd506f9e54d", 28_094_871L, 3_077_044L)));
            default:
                return Collections.emptyList();
        }
    }

    /** Silero VAD from sherpa-onnx's own model release: cuts the audio into spoken sentences. */
    public static final FileSpec VAD = new FileSpec("silero_vad.onnx",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            643_854L, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6");

    // ---------------------------------------------------------------------------------------------
    // Models
    // ---------------------------------------------------------------------------------------------

    private static final String WHISPER_BASE_EN =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en/resolve/59eea950fc76df2453efb57e6c0fd334548e8ffe/";
    private static final String ZIPFORMER_HE =
            "https://huggingface.co/ivrit-ai/zipformer2-66m-streaming-he/resolve/ee769a2a13b887f91572eec349458bfb0fe79e7a/sherpa-onnx/";

    public static final Model ENGLISH = new Model("whisper-base-en", "en", "Whisper base.en (int8)",
            Kind.WHISPER, "OpenAI, converted by sherpa-onnx", "MIT",
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en", 3f,
            new FileSpec("encoder.int8.onnx", WHISPER_BASE_EN + "base.en-encoder.int8.onnx", 29_120_534L,
                    "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823"),
            new FileSpec("decoder.int8.onnx", WHISPER_BASE_EN + "base.en-decoder.int8.onnx", 130_669_978L,
                    "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41"),
            new FileSpec("tokens.txt", WHISPER_BASE_EN + "base.en-tokens.txt", 835_554L,
                    "306cd27f03c1a714eca7108e03d66b7dc042abe8c258b44c199a7ed9838dd930"));

    public static final Model HEBREW = new Model("zipformer2-he", "he", "Zipformer2 66M Hebrew (int8)",
            Kind.ZIPFORMER_STREAMING, "Yakov Kolani, ivrit.ai", "CC-BY-4.0",
            "https://huggingface.co/ivrit-ai/zipformer2-66m-streaming-he", 6f,
            new FileSpec("encoder.int8.onnx", ZIPFORMER_HE + "encoder.int8.onnx", 70_478_964L,
                    "6c6febcb74a09435315a1d872a6539f6e7fc2c333533f14c74edc0e85c49ffcd"),
            new FileSpec("decoder.int8.onnx", ZIPFORMER_HE + "decoder.int8.onnx", 1_049_105L,
                    "feb03e7c8aa761593a9284a6fa1e91259be3702de75f630062256c1a59c5a906"),
            new FileSpec("joiner.int8.onnx", ZIPFORMER_HE + "joiner.int8.onnx", 771_805L,
                    "1d2c6d8e6dabc5eb52de52e95718e9bdfbffbfe7ead3808fb5ffd74e83bd9cae"),
            new FileSpec("tokens.txt", ZIPFORMER_HE + "tokens.txt", 17_086L,
                    "e4ebb5e72a6aeef47437a55fa2308ebbedb7c51c557de7a89bf965c23ea9af4a"));

    public static final List<Model> MODELS = Collections.unmodifiableList(Arrays.asList(ENGLISH, HEBREW));

    /** Languages generated subtitles can do, in menu order. */
    public static List<String> languages() {
        List<String> result = new ArrayList<>();
        for (Model model : MODELS) {
            if (!result.contains(model.language)) {
                result.add(model.language);
            }
        }
        return result;
    }

    /** The model for a language ("iw" is Android's old code for Hebrew), or null. */
    @Nullable
    public static Model forLanguage(@Nullable String language) {
        String code = normalizeLanguage(language);
        if (code == null) {
            return null;
        }
        for (Model model : MODELS) {
            if (model.language.equals(code)) {
                return model;
            }
        }
        return null;
    }

    @Nullable
    public static Model byId(@Nullable String id) {
        for (Model model : MODELS) {
            if (model.id.equals(id)) {
                return model;
            }
        }
        return null;
    }

    /** "en-US" -> "en", "iw" -> "he", "" -> null. */
    @Nullable
    public static String normalizeLanguage(@Nullable String language) {
        if (language == null) {
            return null;
        }
        String code = language.trim().toLowerCase(java.util.Locale.ROOT);
        int cut = code.indexOf('-');
        if (cut < 0) {
            cut = code.indexOf('_');
        }
        if (cut > 0) {
            code = code.substring(0, cut);
        }
        if (code.equals("iw")) {
            return "he";
        }
        return code.isEmpty() ? null : code;
    }

    static long totalDownload(List<FileSpec> files) {
        long total = 0;
        for (FileSpec file : files) {
            total += file.downloadBytes();
        }
        return total;
    }

    /** Hosts a download may start on or be redirected to. Content is checked by hash either way. */
    static boolean isAllowedHost(@Nullable String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(java.util.Locale.ROOT);
        return h.equals("huggingface.co")
                || h.equals("hf.co") || h.endsWith(".hf.co")
                || h.equals("github.com")
                || h.equals("release-assets.githubusercontent.com")
                || h.equals("objects.githubusercontent.com");
    }
}
