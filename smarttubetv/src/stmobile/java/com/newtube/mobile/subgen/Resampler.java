package com.newtube.mobile.subgen;

/**
 * Streaming downmix and resample to the 16 kHz mono the speech models take.
 *
 * <p>Input is interleaved 16-bit PCM at any rate and channel count, fed in arbitrary pieces;
 * output is float samples in [-1, 1]. A short moving-average low-pass runs before the linear
 * interpolation when downsampling, which is plenty for speech (the models look at 80-dim fbank
 * features up to 8 kHz) and keeps this simple and allocation-light.
 */
final class Resampler {
    static final int TARGET_RATE = 16_000;

    private final int mChannels;
    private final double mStep; // input samples per output sample
    private final int mTaps;
    private final float[] mHistory;
    private int mHistoryPos;
    private float mHistorySum;
    private double mPos; // position of the next output sample, in input samples from mPrevIndex
    private float mPrev;
    private boolean mHasPrev;

    Resampler(int inputRate, int channels) {
        if (inputRate <= 0 || channels <= 0) {
            throw new IllegalArgumentException("rate " + inputRate + " channels " + channels);
        }
        mChannels = channels;
        mStep = inputRate / (double) TARGET_RATE;
        mTaps = Math.max(1, (int) Math.round(mStep));
        mHistory = new float[mTaps];
    }

    /** Converts {@code frames} interleaved frames from {@code pcm}; returns the 16 kHz samples. */
    float[] process(short[] pcm, int frames) {
        int capacity = (int) Math.ceil(frames / mStep) + 2;
        float[] out = new float[capacity];
        int n = 0;
        for (int f = 0; f < frames; f++) {
            float sum = 0;
            int base = f * mChannels;
            for (int c = 0; c < mChannels; c++) {
                sum += pcm[base + c];
            }
            float mono = sum / (mChannels * 32768f);

            // Moving-average low-pass over ~one output period.
            mHistorySum += mono - mHistory[mHistoryPos];
            mHistory[mHistoryPos] = mono;
            mHistoryPos = (mHistoryPos + 1) % mTaps;
            float filtered = mHistorySum / mTaps;

            if (!mHasPrev) {
                mPrev = filtered;
                mHasPrev = true;
                mPos = 0;
                out[n++] = filtered;
                mPos += mStep;
                continue;
            }
            // Emit every output sample that falls between mPrev (at 0) and filtered (at 1).
            while (mPos <= 1.0) {
                float t = (float) mPos;
                if (n == out.length) {
                    out = java.util.Arrays.copyOf(out, out.length * 2);
                }
                out[n++] = mPrev + (filtered - mPrev) * t;
                mPos += mStep;
            }
            mPos -= 1.0;
            mPrev = filtered;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }
}
