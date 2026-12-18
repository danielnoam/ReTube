package com.newtube.mobile.subgen;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches one {@link SttCatalog.FileSpec} so that only the exact pinned bytes ever reach the
 * place the engine reads from:
 *
 * <ul>
 *   <li>HTTPS only, and only to the hosts {@link SttCatalog#isAllowedHost} names, redirects
 *       included (followed by hand, at most 5);</li>
 *   <li>never more bytes than the catalog says (a server can't fill the disk);</li>
 *   <li>written to {@code name.part}, hashed while it streams, and only renamed into place when
 *       the size and SHA-256 match - otherwise deleted, with {@link IntegrityException};</li>
 *   <li>made read-only once in place.</li>
 * </ul>
 *
 * The client must carry no API interceptors: nothing about the user goes to these hosts.
 */
final class SecureDownloader {
    private static final int MAX_REDIRECTS = 5;
    private static final int BUFFER = 64 * 1024;

    interface Progress {
        /** @return false to stop. */
        boolean onBytes(long networkBytes);
    }

    /** The bytes don't match the pinned size or SHA-256 (or came from a host that isn't allowed). */
    static final class IntegrityException extends IOException {
        IntegrityException(String message) {
            super(message);
        }
    }

    static final class CancelledException extends IOException {
        CancelledException() {
            super("cancelled");
        }
    }

    private final OkHttpClient mClient;

    SecureDownloader(OkHttpClient baseClient) {
        // Redirects by hand, so every hop's host is checked before a byte is read from it.
        mClient = baseClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    /**
     * Makes {@code dir/spec.name} hold exactly the pinned file. A file already there is
     * re-checked and kept when it matches.
     */
    @NonNull
    File fetch(SttCatalog.FileSpec spec, File dir, Progress progress) throws IOException {
        File target = new File(dir, spec.name);
        if (target.isFile() && matches(target, spec)) {
            return target;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        File part = new File(dir, spec.name + ".part");
        deleteQuietly(part);
        deleteQuietly(target);

        try (Response response = open(spec)) {
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("empty body");
            }
            MessageDigest digest = sha256();
            try (InputStream in = body.byteStream(); OutputStream out = new FileOutputStream(part)) {
                if (spec.rangeStart >= 0) {
                    inflateRange(in, out, digest, spec, progress);
                } else {
                    copyBounded(in, out, digest, spec, progress);
                }
            }
            String actual = hex(digest.digest());
            if (part.length() != spec.size || !actual.equalsIgnoreCase(spec.sha256)) {
                throw new IntegrityException("checksum mismatch for " + spec.name);
            }
        } catch (IOException | RuntimeException e) {
            deleteQuietly(part);
            throw e;
        }

        if (!part.renameTo(target)) {
            deleteQuietly(part);
            throw new IOException("cannot move " + spec.name + " into place");
        }
        //noinspection ResultOfMethodCallIgnored
        target.setReadOnly();
        return target;
    }

    /** Size and SHA-256 of a file on disk against the catalog. */
    static boolean matches(File file, SttCatalog.FileSpec spec) {
        if (!file.isFile() || file.length() != spec.size) {
            return false;
        }
        try {
            return spec.sha256.equalsIgnoreCase(sha256Of(file));
        } catch (IOException e) {
            return false;
        }
    }

    static String sha256Of(File file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
        }
        return hex(digest.digest());
    }

    // ---------------------------------------------------------------------------------------------

    private Response open(SttCatalog.FileSpec spec) throws IOException {
        HttpUrl url = checkedUrl(HttpUrl.parse(spec.url));
        for (int hop = 0; ; hop++) {
            Request.Builder request = new Request.Builder().url(url)
                    .header("User-Agent", "ReTube")
                    .header("Accept-Encoding", "identity");
            if (spec.rangeStart >= 0) {
                request.header("Range", "bytes=" + spec.rangeStart + "-" + (spec.rangeStart + spec.rangeLength - 1));
            }
            Response response = mClient.newCall(request.build()).execute();
            int code = response.code();
            if (code >= 300 && code < 400) {
                String location = response.header("Location");
                response.close();
                if (location == null || hop >= MAX_REDIRECTS) {
                    throw new IOException("bad redirect");
                }
                url = checkedUrl(url.resolve(location));
                continue;
            }
            boolean ok = spec.rangeStart >= 0 ? code == 206 : code == 200;
            if (!ok) {
                response.close();
                throw new IOException("HTTP " + code + " for " + spec.name);
            }
            return response;
        }
    }

    /** HTTPS and an allowed host, or an {@link IntegrityException}. */
    static HttpUrl checkedUrl(@Nullable HttpUrl url) throws IntegrityException {
        if (url == null || !url.isHttps() || !SttCatalog.isAllowedHost(url.host())) {
            throw new IntegrityException("refused address " + (url != null ? url.host() : "null"));
        }
        return url;
    }

    private static void copyBounded(InputStream in, OutputStream out, MessageDigest digest,
                                    SttCatalog.FileSpec spec, Progress progress) throws IOException {
        byte[] buf = new byte[BUFFER];
        long written = 0;
        int n;
        long lastReport = 0;
        while ((n = in.read(buf)) > 0) {
            if (written + n > spec.size) {
                throw new IntegrityException("more bytes than expected for " + spec.name);
            }
            out.write(buf, 0, n);
            digest.update(buf, 0, n);
            written += n;
            if (written - lastReport >= BUFFER * 4 || written == spec.size) {
                lastReport = written;
                if (!progress.onBytes(written)) {
                    throw new CancelledException();
                }
            }
        }
    }

    /** Inflates one raw-deflate archive member as it arrives; never more than the pinned sizes. */
    static void inflateRange(InputStream in, OutputStream out, MessageDigest digest,
                             SttCatalog.FileSpec spec, Progress progress) throws IOException {
        Inflater inflater = new Inflater(true);
        try {
            byte[] input = new byte[BUFFER];
            byte[] output = new byte[BUFFER];
            long received = 0;
            long written = 0;
            long lastReport = 0;
            int n;
            while (!inflater.finished() && (n = in.read(input)) > 0) {
                received += n;
                if (received > spec.rangeLength) {
                    throw new IntegrityException("more bytes than expected for " + spec.name);
                }
                inflater.setInput(input, 0, n);
                while (true) {
                    int produced;
                    try {
                        produced = inflater.inflate(output);
                    } catch (DataFormatException e) {
                        throw new IntegrityException("corrupt data for " + spec.name);
                    }
                    if (produced == 0) {
                        break;
                    }
                    if (written + produced > spec.size) {
                        throw new IntegrityException("more bytes than expected for " + spec.name);
                    }
                    out.write(output, 0, produced);
                    digest.update(output, 0, produced);
                    written += produced;
                }
                if (received - lastReport >= BUFFER * 4 || received == spec.rangeLength) {
                    lastReport = received;
                    if (!progress.onBytes(received)) {
                        throw new CancelledException();
                    }
                }
            }
            if (!inflater.finished()) {
                throw new IntegrityException("truncated data for " + spec.name);
            }
        } finally {
            inflater.end();
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    static void deleteQuietly(File file) {
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.setWritable(true);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
