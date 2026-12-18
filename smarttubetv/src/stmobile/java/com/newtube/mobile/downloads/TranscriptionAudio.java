package com.newtube.mobile.downloads;

import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;
import com.newtube.mobile.player.Media3SourceFactory;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * The audio a video's generated subtitles are made from: its original-language AAC track,
 * the smallest one (itag 139, 48 kbit/s, when offered; else 140), fetched the way downloads
 * fetch googlevideo (CLAUDE.md): {@link StreamFetcher} over {@code MediaHttpClient}, and a
 * refused link recovered like {@code ErrorFixerController} - quarantine the route, rotate the
 * client, re-resolve the same itag - never by retrying the same link.
 */
public final class TranscriptionAudio {
    private static final String TAG = "TranscriptionAudio";
    private static final int MAX_ROUTE_ATTEMPTS = 4;
    private static final String SMALL_AAC_ITAG = "139";

    public interface Progress {
        /** @return false to stop. */
        boolean onBytes(long done, long total);
    }

    public static final class CancelledException extends IOException {
        CancelledException() {
            super("cancelled");
        }
    }

    private TranscriptionAudio() {
    }

    /** Fills {@code target} with the video's audio (resuming a partial file of the same itag). */
    public static void fetch(String videoId, File target, Progress progress) throws IOException {
        StreamFetcher fetcher = new StreamFetcher(Media3SourceFactory.MEDIA_USER_AGENT);
        for (int attempt = 1; ; attempt++) {
            MediaFormat audio = resolve(videoId);
            File itagMark = new File(target.getPath() + ".itag");
            String itag = audio.getITag();
            if (target.exists() && !itag.equals(readSmall(itagMark))) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            writeSmall(itagMark, itag);
            long length = DownloadOptions.lengthOf(audio);
            NetPath.log("subgen audio video=" + videoId + " itag=" + itag + " lang=" + audio.getLanguage()
                    + " bytes=" + length + " attempt=" + attempt);
            try {
                fetcher.fetch(audio.getUrl(), target, length, progress::onBytes);
                return;
            } catch (StreamFetcher.CancelledException e) {
                throw new CancelledException();
            } catch (StreamFetcher.UrlRefusedException refused) {
                if (attempt >= MAX_ROUTE_ATTEMPTS) {
                    throw refused;
                }
                Log.w(TAG, "links refused (route " + attempt + "/" + MAX_ROUTE_ATTEMPTS + "), rotating client: " + refused);
                VideoInfoService.instance().anchorRouteToVideo(videoId);
                VideoInfoService.instance().markCurrentPlaybackRouteForbidden();
                YouTubeServiceManager.instance().applyNoPlaybackFix();
            }
        }
    }

    /**
     * The spoken language as YouTube tags the original audio track ("en (original)" -> "en"),
     * or null when the video has a single, untagged track.
     */
    @Nullable
    public static String spokenLanguage(@Nullable MediaItemFormatInfo info) {
        if (info == null) {
            return null;
        }
        return spokenLanguage(info.getAdaptiveFormats());
    }

    @Nullable
    static String spokenLanguage(@Nullable List<MediaFormat> formats) {
        if (formats == null) {
            return null;
        }
        for (MediaFormat format : formats) {
            String language = format.getLanguage();
            if (language == null || !"original".equals(DownloadOptions.audioVariantOf(language))) {
                continue;
            }
            int space = language.indexOf(' ');
            String code = space > 0 ? language.substring(0, space) : language;
            return code.isEmpty() ? null : code;
        }
        return null;
    }

    private static MediaFormat resolve(String videoId) throws IOException {
        MediaItemFormatInfo info;
        try {
            info = YouTubeMediaItemService.instance().getFormatInfoObserve(videoId).blockingFirst();
        } catch (RuntimeException e) {
            throw new IOException("format info unavailable: " + e.getMessage(), e);
        }
        if (info == null || info.isUnplayable()) {
            throw new IOException("video unavailable");
        }
        if (info.isLive()) {
            throw new IOException("live video");
        }
        List<MediaFormat> formats = info.getAdaptiveFormats();
        MediaFormat audio = DownloadOptions.pickAudio(formats, SMALL_AAC_ITAG, null);
        if (audio == null) {
            audio = DownloadOptions.pickAudio(formats);
        }
        if (audio == null || audio.getUrl() == null) {
            throw new IOException("no audio track");
        }
        return audio;
    }

    @Nullable
    private static String readSmall(File file) {
        if (!file.isFile()) {
            return null;
        }
        try {
            byte[] bytes = new byte[(int) Math.min(64, file.length())];
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                int n = in.read(bytes);
                return n > 0 ? new String(bytes, 0, n, "UTF-8").trim() : null;
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeSmall(File file, String value) throws IOException {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            out.write(value.getBytes("UTF-8"));
        }
    }
}
