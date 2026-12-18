package com.newtube.mobile.subgen;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.Random;
import java.util.zip.Deflater;

import okhttp3.HttpUrl;

public class SecureDownloaderTest {
    private static byte[] deflateRaw(byte[] data) {
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!deflater.finished()) {
            out.write(buf, 0, deflater.deflate(buf));
        }
        deflater.end();
        return out.toByteArray();
    }

    private static SttCatalog.FileSpec spec(byte[] raw, byte[] compressed) {
        return new SttCatalog.FileSpec("lib.so", "https://github.com/x", raw.length,
                SecureDownloader.hex(sha(raw)), 100, compressed.length);
    }

    private static byte[] sha(byte[] data) {
        MessageDigest digest = SecureDownloader.sha256();
        digest.update(data);
        return digest.digest();
    }

    @Test
    public void inflatesARangeAndHashesTheResult() throws Exception {
        byte[] raw = new byte[200_000];
        new Random(1).nextBytes(raw);
        for (int i = 0; i < raw.length; i += 3) {
            raw[i] = 0; // compressible
        }
        byte[] compressed = deflateRaw(raw);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MessageDigest digest = SecureDownloader.sha256();
        SecureDownloader.inflateRange(new ByteArrayInputStream(compressed), out, digest, spec(raw, compressed), b -> true);
        assertArrayEquals(raw, out.toByteArray());
        assertEquals(SecureDownloader.hex(sha(raw)), SecureDownloader.hex(digest.digest()));
    }

    @Test
    public void refusesMoreOutputThanPinned() throws Exception {
        byte[] raw = new byte[50_000];
        byte[] compressed = deflateRaw(raw);
        SttCatalog.FileSpec small = new SttCatalog.FileSpec("lib.so", "https://github.com/x", 1000,
                "00", 0, compressed.length);
        try {
            SecureDownloader.inflateRange(new ByteArrayInputStream(compressed), new ByteArrayOutputStream(),
                    SecureDownloader.sha256(), small, b -> true);
            fail();
        } catch (SecureDownloader.IntegrityException expected) {
        }
    }

    @Test
    public void refusesTruncatedOrCorruptData() throws Exception {
        byte[] raw = new byte[50_000];
        new Random(2).nextBytes(raw);
        byte[] compressed = deflateRaw(raw);
        byte[] cut = java.util.Arrays.copyOf(compressed, compressed.length / 2);
        try {
            SecureDownloader.inflateRange(new ByteArrayInputStream(cut), new ByteArrayOutputStream(),
                    SecureDownloader.sha256(), spec(raw, compressed), b -> true);
            fail();
        } catch (SecureDownloader.IntegrityException expected) {
        }
    }

    @Test
    public void onlyHttpsToAllowedHosts() throws Exception {
        SecureDownloader.checkedUrl(HttpUrl.parse("https://huggingface.co/a/b"));
        for (String bad : new String[]{"http://huggingface.co/a", "https://example.com/a", "https://hf.co.example.com/x"}) {
            try {
                SecureDownloader.checkedUrl(HttpUrl.parse(bad));
                fail(bad);
            } catch (SecureDownloader.IntegrityException expected) {
            }
        }
    }

    @Test
    public void cancelStops() throws Exception {
        byte[] raw = new byte[600_000];
        new Random(3).nextBytes(raw);
        byte[] compressed = deflateRaw(raw);
        try {
            SecureDownloader.inflateRange(new ByteArrayInputStream(compressed), new ByteArrayOutputStream(),
                    SecureDownloader.sha256(), spec(raw, compressed), b -> false);
            fail();
        } catch (SecureDownloader.CancelledException expected) {
        }
    }
}
