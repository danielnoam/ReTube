package com.newtube.mobile.subgen;

import android.content.Context;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Speech to subtitle lines. Silero VAD cuts the 16 kHz audio into spoken stretches (at most
 * {@link #MAX_SEGMENT_S} s, so a line stays readable and Whisper stays inside its 30 s window);
 * each stretch is recognized on its own and comes back as cues with its own timing.
 *
 * <p>Not thread-safe; one per job. {@link #close()} frees the native memory.
 */
final class Transcriber implements AutoCloseable {
    private static final int RATE = Resampler.TARGET_RATE;
    private static final int VAD_WINDOW = 512;
    private static final float MAX_SEGMENT_S = 8f;

    interface Listener {
        void onCues(List<SubCue> cues);
    }

    private final SttCatalog.Model mModel;
    private final Vad mVad;
    private final OfflineRecognizer mWhisper;
    private final OnlineRecognizer mZipformer;
    private final Listener mListener;
    private final float[] mWindow = new float[VAD_WINDOW];
    private int mWindowFill;

    /** Loads the engine (checked, see {@link EngineLoader}) and the model for {@code model}. */
    static Transcriber create(Context context, SttCatalog.Model model, Listener listener) throws IOException {
        EngineLoader.load(context);
        return new Transcriber(new File(SttStorage.vadDir(context), SttCatalog.VAD.name),
                SttStorage.modelDir(context, model), model, listener);
    }

    /** With the engine already loaded; the desktop check runs it this way, without Android. */
    Transcriber(File vadModel, File dir, SttCatalog.Model model, Listener listener) {
        mModel = model;
        mListener = listener;
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));

        mVad = new Vad(VadModelConfig.builder()
                .setSileroVadModelConfig(SileroVadModelConfig.builder()
                        .setModel(vadModel.getAbsolutePath())
                        .setThreshold(0.5f)
                        .setMinSilenceDuration(0.3f)
                        .setMinSpeechDuration(0.25f)
                        .setMaxSpeechDuration(MAX_SEGMENT_S)
                        .setWindowSize(VAD_WINDOW)
                        .build())
                .setSampleRate(RATE)
                .setNumThreads(1)
                .setDebug(false)
                .build());

        if (model.kind == SttCatalog.Kind.WHISPER) {
            mZipformer = null;
            mWhisper = new OfflineRecognizer(OfflineRecognizerConfig.builder()
                    .setFeatureConfig(FeatureConfig.builder().setSampleRate(RATE).setFeatureDim(80).build())
                    .setOfflineModelConfig(OfflineModelConfig.builder()
                            .setWhisper(OfflineWhisperModelConfig.builder()
                                    .setEncoder(path(dir, "encoder.int8.onnx"))
                                    .setDecoder(path(dir, "decoder.int8.onnx"))
                                    .setLanguage(model.language)
                                    .setTask("transcribe")
                                    .build())
                            .setTokens(path(dir, "tokens.txt"))
                            .setNumThreads(threads)
                            .setDebug(false)
                            .build())
                    .setDecodingMethod("greedy_search")
                    .build());
        } else {
            mWhisper = null;
            mZipformer = new OnlineRecognizer(OnlineRecognizerConfig.builder()
                    .setFeatureConfig(FeatureConfig.builder().setSampleRate(RATE).setFeatureDim(80).build())
                    .setOnlineModelConfig(OnlineModelConfig.builder()
                            .setTransducer(OnlineTransducerModelConfig.builder()
                                    .setEncoder(path(dir, "encoder.int8.onnx"))
                                    .setDecoder(path(dir, "decoder.int8.onnx"))
                                    .setJoiner(path(dir, "joiner.int8.onnx"))
                                    .build())
                            .setTokens(path(dir, "tokens.txt"))
                            .setModelType("zipformer2")
                            .setNumThreads(threads)
                            .setDebug(false)
                            .build())
                    .setEnableEndpoint(false)
                    .setDecodingMethod("greedy_search")
                    .build());
        }
    }

    /** Feeds 16 kHz mono samples; finished segments come out through the listener. */
    void accept(float[] samples) {
        int i = 0;
        while (i < samples.length) {
            int n = Math.min(VAD_WINDOW - mWindowFill, samples.length - i);
            System.arraycopy(samples, i, mWindow, mWindowFill, n);
            mWindowFill += n;
            i += n;
            if (mWindowFill == VAD_WINDOW) {
                mVad.acceptWaveform(mWindow.clone());
                mWindowFill = 0;
                drain();
            }
        }
    }

    /** End of audio: whatever the VAD still holds is recognized. */
    void finish() {
        if (mWindowFill > 0) {
            float[] tail = new float[VAD_WINDOW];
            System.arraycopy(mWindow, 0, tail, 0, mWindowFill);
            mVad.acceptWaveform(tail);
            mWindowFill = 0;
        }
        mVad.flush();
        drain();
    }

    private void drain() {
        while (!mVad.empty()) {
            SpeechSegment segment = mVad.front();
            mVad.pop();
            float[] samples = segment.getSamples();
            long startMs = segment.getStart() * 1000L / RATE;
            long endMs = startMs + samples.length * 1000L / RATE;
            String text = recognize(samples);
            List<SubCue> cues = SubCue.fromSegment(startMs, endMs, text);
            if (!cues.isEmpty()) {
                mListener.onCues(cues);
            }
        }
    }

    private String recognize(float[] samples) {
        if (mWhisper != null) {
            OfflineStream stream = mWhisper.createStream();
            try {
                stream.acceptWaveform(samples, RATE);
                mWhisper.decode(stream);
                return mWhisper.getResult(stream).getText();
            } finally {
                stream.release();
            }
        }
        OnlineStream stream = mZipformer.createStream();
        try {
            stream.acceptWaveform(samples, RATE);
            // Silence flushes the last 1.28 s chunk out of the streaming encoder (model README).
            stream.acceptWaveform(new float[(int) (1.5f * RATE)], RATE);
            stream.inputFinished();
            while (mZipformer.isReady(stream)) {
                mZipformer.decode(stream);
            }
            return mZipformer.getResult(stream).getText();
        } finally {
            stream.release();
        }
    }

    private static String path(File dir, String name) {
        return new File(dir, name).getAbsolutePath();
    }

    SttCatalog.Model model() {
        return mModel;
    }

    @Override
    public void close() {
        mVad.release();
        if (mWhisper != null) {
            mWhisper.release();
        }
        if (mZipformer != null) {
            mZipformer.release();
        }
    }
}
