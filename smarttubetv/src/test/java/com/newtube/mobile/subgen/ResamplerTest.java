package com.newtube.mobile.subgen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ResamplerTest {
    private static short[] tone(int rate, int channels, double hz, int frames) {
        short[] pcm = new short[frames * channels];
        for (int f = 0; f < frames; f++) {
            short v = (short) (Math.sin(2 * Math.PI * hz * f / rate) * 16000);
            for (int c = 0; c < channels; c++) {
                pcm[f * channels + c] = v;
            }
        }
        return pcm;
    }

    @Test
    public void outputLengthMatchesTheRateRatioAcrossPieces() {
        Resampler resampler = new Resampler(44_100, 2);
        short[] pcm = tone(44_100, 2, 440, 44_100);
        int total = 0;
        // Odd-sized pieces, as a decoder hands them out.
        int[] sizes = {1024, 333, 4096, 17};
        int offset = 0;
        int i = 0;
        while (offset < 44_100) {
            int frames = Math.min(sizes[i++ % sizes.length], 44_100 - offset);
            short[] piece = new short[frames * 2];
            System.arraycopy(pcm, offset * 2, piece, 0, frames * 2);
            total += resampler.process(piece, frames).length;
            offset += frames;
        }
        assertTrue("got " + total, Math.abs(total - 16_000) <= 2);
    }

    @Test
    public void keepsASpeechBandToneAndStaysInRange() {
        Resampler resampler = new Resampler(48_000, 1);
        float[] out = resampler.process(tone(48_000, 1, 300, 48_000), 48_000);
        assertEquals(16_000, out.length, 2);
        float peak = 0;
        int crossings = 0;
        for (int i = 1; i < out.length; i++) {
            peak = Math.max(peak, Math.abs(out[i]));
            if ((out[i - 1] < 0) != (out[i] < 0)) {
                crossings++;
            }
        }
        assertTrue(peak <= 1f);
        assertTrue("peak " + peak, peak > 0.4f); // 300 Hz passes the low-pass
        assertEquals(600, crossings, 10); // still 300 Hz
    }

    @Test
    public void sixteenKilohertzMonoPassesThrough() {
        Resampler resampler = new Resampler(16_000, 1);
        short[] pcm = {0, 16384, -16384, 32767};
        float[] out = resampler.process(pcm, 4);
        assertEquals(4, out.length);
        assertEquals(0.5f, out[1], 1e-4);
    }
}
