package com.newtube.mobile.subgen;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Decodes the audio of a file (an audio download, or a finished video download) with the phone's own decoder ({@link MediaCodec}) and streams it out as
 * 16 kHz mono float samples, in pieces, so an hour of audio never sits in memory at once.
 */
final class AudioDecoder {
    private static final long TIMEOUT_US = 10_000;

    interface Sink {
        /**
         * @param samples  16 kHz mono samples, in order
         * @param positionMs where the source is, for progress
         * @return false to stop
         */
        boolean onSamples(float[] samples, long positionMs) throws IOException;
    }

    static final class StoppedException extends IOException {
        StoppedException() {
            super("stopped");
        }
    }

    /** Where the audio is read from: a file of the app's own, or a finished download's Uri. */
    interface Source {
        void open(MediaExtractor extractor) throws IOException;

        static Source of(File file) {
            return extractor -> extractor.setDataSource(file.getAbsolutePath());
        }

        static Source of(Context context, Uri uri) {
            Context app = context.getApplicationContext();
            return extractor -> extractor.setDataSource(app, uri, null);
        }
    }

    private AudioDecoder() {
    }

    /** @return the source's duration in ms, or -1 when the container doesn't say. */
    static long durationMs(Source source) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            source.open(extractor);
            int track = audioTrack(extractor);
            MediaFormat format = extractor.getTrackFormat(track);
            return format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) / 1000 : -1;
        } finally {
            extractor.release();
        }
    }

    static void decode(Source source, Sink sink) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            source.open(extractor);
            int track = audioTrack(extractor);
            extractor.selectTrack(track);
            MediaFormat input = extractor.getTrackFormat(track);
            String mime = input.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(input, null, null, 0);
            codec.start();

            int sampleRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            Resampler resampler = new Resampler(sampleRate, channels);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            short[] pcm = new short[0];

            while (!outputDone) {
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(TIMEOUT_US);
                    if (inIndex >= 0) {
                        ByteBuffer buffer = codec.getInputBuffer(inIndex);
                        int size = buffer != null ? extractor.readSampleData(buffer, 0) : -1;
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US);
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat output = codec.getOutputFormat();
                    int rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    int ch = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (rate != sampleRate || ch != channels) {
                        sampleRate = rate;
                        channels = ch;
                        resampler = new Resampler(sampleRate, channels);
                    }
                } else if (outIndex >= 0) {
                    if (info.size > 0) {
                        ByteBuffer buffer = codec.getOutputBuffer(outIndex);
                        if (buffer != null) {
                            buffer.position(info.offset);
                            buffer.limit(info.offset + info.size);
                            ShortBuffer shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer();
                            int count = shorts.remaining();
                            if (pcm.length < count) {
                                pcm = new short[count];
                            }
                            shorts.get(pcm, 0, count);
                            float[] samples = resampler.process(pcm, count / channels);
                            if (!sink.onSamples(samples, info.presentationTimeUs / 1000)) {
                                throw new StoppedException();
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException("audio decode failed: " + e.getMessage(), e);
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (RuntimeException ignored) {
                }
                codec.release();
            }
            extractor.release();
        }
    }

    private static int audioTrack(MediaExtractor extractor) throws IOException {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                return i;
            }
        }
        throw new IOException("no audio track in file");
    }
}
