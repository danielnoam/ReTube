package com.newtube.mobile.downloads;

import android.content.Context;
import android.media.MediaMuxer;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment;
import com.liskovsoft.smartyoutubetv2.common.prefs.SponsorBlockData;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.player.Media3SourceFactory;
import com.newtube.mobile.stats.LocalStats;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Runs one {@link DownloadItem} to completion on the service's worker thread: fetch the parts,
 * fetch the thumbnail, mux, publish. Progress lands on the item and goes out through the
 * registry; the service turns it into the notification.
 */
final class DownloadJob {
    private static final String TAG = DownloadJob.class.getSimpleName();

    interface Listener {
        void onProgress(DownloadItem item);
    }

    private final Context mContext;
    private final DownloadItem mItem;
    private final DownloadRegistry mRegistry;
    private final DownloadStorage mStorage;
    private final StreamFetcher mFetcher;
    private final Listener mListener;
    private long mLastNotifyMs;

    DownloadJob(Context context, DownloadItem item, DownloadRegistry registry, Listener listener) {
        mContext = context.getApplicationContext();
        mItem = item;
        mRegistry = registry;
        mStorage = new DownloadStorage(mContext);
        mFetcher = new StreamFetcher(Media3SourceFactory.MEDIA_USER_AGENT);
        mListener = listener;
    }

    void run() {
        mItem.state = DownloadItem.STATE_DOWNLOADING;
        mItem.error = null;
        mRegistry.notifyChanged();

        File videoPart = null;
        File audioPart = null;

        try {
            if (mItem.needsResolve()) {
                resolveChoice();
            }
            videoPart = mItem.isAudioOnly() ? null : new File(DownloadRegistry.partsDir(mContext), mItem.id + ".video");
            audioPart = mItem.audioItag != null ? new File(DownloadRegistry.partsDir(mContext), mItem.id + ".audio") : null;
            fetchThumbnail();
            fetchParts(videoPart, audioPart);
            if (mItem.cancelRequested) {
                throw new StreamFetcher.CancelledException();
            }
            publish(videoPart, audioPart);
            mItem.state = DownloadItem.STATE_DONE;
            mItem.error = null;
            LocalStats.recordDownload(mContext, mItem.isAudioOnly());
            retirePreviousCopies();
            deleteParts(videoPart, audioPart);
            DownloadSubgen.startIfWanted(mContext, mItem);
        } catch (StreamFetcher.CancelledException e) {
            deleteParts(videoPart, audioPart);
            mRegistry.remove(mItem);
            return;
        } catch (UnavailableException e) {
            Log.w(TAG, "video unavailable: " + e);
            fail(e.reason != null ? e.reason : mContext.getString(R.string.mobile_download_unavailable));
        } catch (StreamFetcher.UrlRefusedException e) {
            Log.w(TAG, "download refused: " + e);
            fail(mContext.getString(R.string.mobile_download_error_link));
        } catch (IOException e) {
            Log.w(TAG, "download failed: " + e);
            fail(mContext.getString(R.string.mobile_download_error_generic));
        } catch (RuntimeException e) {
            Log.e(TAG, "download crashed", e);
            fail(mContext.getString(R.string.mobile_download_error_generic));
        }

        mRegistry.notifyChanged();
    }

    private void fail(String message) {
        mItem.state = DownloadItem.STATE_FAILED;
        mItem.error = message;
    }

    /** The video can't be downloaded at all (private, removed, live): Retry would not help. */
    static final class UnavailableException extends IOException {
        @Nullable final String reason;

        UnavailableException(@Nullable String reason) {
            super("unavailable: " + reason);
            this.reason = reason;
        }
    }

    // ---------------------------------------------------------------------------------
    // Fetch
    // ---------------------------------------------------------------------------------

    /**
     * A playlist video: its formats are fetched now, at its turn, not when the playlist was queued
     * (200 videos would otherwise mean 200 format requests up front, and links that expire before
     * they are used). The wanted rung, or the highest one below it, becomes this item's itags.
     */
    private void resolveChoice() throws IOException {
        MediaItemFormatInfo info;
        try {
            info = YouTubeMediaItemService.instance().getFormatInfoObserve(mItem.videoId).blockingFirst();
        } catch (RuntimeException e) {
            throw new IOException("format info unavailable: " + e.getMessage(), e);
        }
        if (info == null) {
            throw new IOException("no format info");
        }
        if (info.isUnplayable()) {
            throw new UnavailableException(info.getPlayabilityReason());
        }
        if (info.isLive()) {
            throw new UnavailableException(mContext.getString(R.string.mobile_download_unavailable_live));
        }
        // MediaMuxer's WebM writer takes Opus from Android 10, as in the picker.
        List<DownloadOption> options = DownloadOptions.build(info.getAdaptiveFormats(), info.getUrlFormats(),
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q);
        DownloadOption option = DownloadOptions.pickAtOrBelow(options, mItem.targetQuality);
        if (option == null) {
            throw new UnavailableException(null);
        }
        mItem.qualityLabel = option.qualityLabel;
        mItem.videoItag = option.video != null ? option.video.getITag() : null;
        mItem.audioItag = option.audio != null ? option.audio.getITag() : null;
        mItem.videoUrl = option.video != null ? option.video.getUrl() : null;
        mItem.audioUrl = option.audio != null ? option.audio.getUrl() : null;
        mItem.audioTrack = DownloadOptions.audioTrackKey(option.audio);
        mItem.videoLength = DownloadOptions.lengthOf(option.video);
        mItem.audioLength = DownloadOptions.lengthOf(option.audio);
        mItem.bytesTotal = option.totalBytes;
        mItem.webm = option.isWebm();
        if (mItem.subtitleSpec != null && SubtitlePicker.pick(DownloadSubtitles.tracksOf(info), mItem.subtitleSpec).isEmpty()) {
            mItem.subtitleSpec = null;
        }
        NetPath.log("download playlist-resolve video=" + mItem.videoId + " wanted=" + mItem.targetQuality
                + " got=" + (option.isAudioOnly() ? "audio" : option.qualityLabel));
        mRegistry.notifyChanged();
    }

    private void fetchThumbnail() {
        if (mItem.thumbPath != null && new File(mItem.thumbPath).exists()) {
            return;
        }
        if (mItem.thumbUrl == null) {
            return;
        }
        File thumb = new File(DownloadRegistry.dir(mContext), mItem.id + ".jpg");
        if (mFetcher.fetchSmall(mItem.thumbUrl, thumb) != null) {
            mItem.thumbPath = thumb.getAbsolutePath();
        }
    }

    /** Client routes to walk when googlevideo refuses the links, like the player's remint loop. */
    private static final int MAX_ROUTE_ATTEMPTS = 4;

    private void fetchParts(@Nullable File videoPart, @Nullable File audioPart) throws IOException {
        // The URLs from the enqueue moment serve a fresh job; a Retry (or a link the server
        // meanwhile refused) resolves the same itags again from a fresh format info.
        if (mItem.videoUrl == null && mItem.audioUrl == null) {
            resolveUrls(videoPart, audioPart);
        } else if (mItem.audioUrl != null) {
            NetPath.log("download audio enqueue video=" + mItem.videoId + " itag=" + mItem.audioItag
                    + " track=" + mItem.audioTrack);
        }

        for (int attempt = 1; ; attempt++) {
            try {
                fetchPartsOnce(videoPart, audioPart);
                return;
            } catch (StreamFetcher.UrlRefusedException refused) {
                if (attempt >= MAX_ROUTE_ATTEMPTS) {
                    throw refused;
                }
                // A media 403 is the ordinary fate of one /player client's links (the TV routes
                // without a PO token, measured on the Pixel: the player itself gets it and
                // recovers). Do exactly what ErrorFixerController does: quarantine the route,
                // rotate the client, mint fresh links for the same itags.
                Log.w(TAG, "links refused (route " + attempt + "/" + MAX_ROUTE_ATTEMPTS + "), rotating client: " + refused);
                NetPath.log("download route-refused attempt=" + attempt + " video=" + mItem.videoId);
                // Blame the client that served THIS item's links, not whatever the player or a
                // preload resolved last (netbench audit C-12).
                VideoInfoService.instance().anchorRouteToVideo(mItem.videoId);
                VideoInfoService.instance().markCurrentPlaybackRouteForbidden();
                YouTubeServiceManager.instance().applyNoPlaybackFix();
                resolveUrls(videoPart, audioPart);
            }
        }
    }

    private void fetchPartsOnce(@Nullable File videoPart, @Nullable File audioPart) throws IOException {
        long videoLen = mItem.videoLength;
        long audioLen = mItem.audioLength;
        long total = videoLen > 0 && (audioPart == null || audioLen > 0) ? videoLen + Math.max(0, audioLen) : -1;
        if (total > 0) {
            mItem.bytesTotal = total;
        }

        final long[] done = {0, 0};
        if (videoPart != null) {
            if (mItem.videoUrl == null) {
                throw new IOException("no video link");
            }
            mFetcher.fetch(mItem.videoUrl, videoPart, videoLen, (fileBytes, streamTotal) -> {
                done[0] = fileBytes;
                return report(done[0] + done[1]);
            });
            done[0] = videoPart.length();
        }
        if (audioPart != null) {
            if (mItem.audioUrl == null) {
                throw new IOException("no audio link");
            }
            // Synced before any byte: what the part holds must survive a process death.
            DownloadOptions.writeAudioPartTrack(audioPart, mItem.audioTrack);
            mFetcher.fetch(mItem.audioUrl, audioPart, audioLen, (fileBytes, streamTotal) -> {
                done[1] = fileBytes;
                return report(done[0] + done[1]);
            });
            done[1] = audioPart.length();
        }
        report(done[0] + done[1]);
    }

    private boolean report(long bytesDone) {
        mItem.bytesDone = bytesDone;
        long now = System.currentTimeMillis();
        if (now - mLastNotifyMs >= 500) {
            mLastNotifyMs = now;
            mRegistry.notifyChanged();
            mListener.onProgress(mItem);
        }
        return !mItem.cancelRequested;
    }

    /**
     * Fresh links for the itags this item was created with. A part file kept from an earlier
     * attempt is only resumed when it provably holds a prefix of the stream just resolved:
     * {@link StreamFetcher#fetch} appends from the file's length, so bytes of another language
     * variant (an item saved before the track was recorded, or a variant that vanished and fell
     * back to the original) would be spliced with the new stream, or skip the fetch outright
     * when the stale part is already longer.
     */
    private void resolveUrls(@Nullable File videoPart, @Nullable File audioPart) throws IOException {
        MediaItemFormatInfo info;
        try {
            info = YouTubeMediaItemService.instance()
                    .getFormatInfoObserve(mItem.videoId).blockingFirst();
        } catch (RuntimeException e) {
            throw new IOException("format info unavailable: " + e.getMessage(), e);
        }
        if (info == null || info.isUnplayable()) {
            throw new IOException("video unavailable");
        }

        MediaFormat video = mItem.videoItag != null ? findByItag(info.getAdaptiveFormats(), mItem.videoItag) : null;
        if (video == null && mItem.videoItag != null) {
            video = findByItag(info.getUrlFormats(), mItem.videoItag);
        }
        // Not findByItag: every language variant of a dubbed video shares the audio itag, and
        // the first one listed is often an auto-dub (issue #29). Same language as the picker chose.
        MediaFormat audio = mItem.audioItag != null
                ? DownloadOptions.pickAudio(info.getAdaptiveFormats(), mItem.audioItag, mItem.audioTrack) : null;

        if (mItem.videoItag != null && video == null) {
            throw new StreamFetcher.UrlRefusedException(0);
        }
        if (mItem.audioItag != null && audio == null) {
            throw new StreamFetcher.UrlRefusedException(0);
        }

        mItem.videoUrl = video != null ? video.getUrl() : null;
        mItem.audioUrl = audio != null ? audio.getUrl() : null;
        long videoLength = DownloadOptions.lengthOf(video);
        long audioLength = DownloadOptions.lengthOf(audio);
        String resolvedTrack = DownloadOptions.audioTrackKey(audio);

        if (videoPart != null && DownloadOptions.mustRestartPart(lengthOfPart(videoPart), videoLength)) {
            NetPath.log("download part-reset video=" + mItem.videoId + " part=video bytes=" + videoPart.length());
            deletePart(videoPart);
        }
        // The part's identity is its sidecar (written by fetchPartsOnce), not mItem.audioTrack:
        // the registry write is async and may not land before a process death.
        if (audioPart != null && audio != null
                && DownloadOptions.mustRestartAudioPart(audioPart, resolvedTrack, audioLength)) {
            NetPath.log("download part-reset video=" + mItem.videoId + " part=audio bytes=" + audioPart.length()
                    + " stored=" + DownloadOptions.readAudioPartTrack(audioPart) + " resolved=" + resolvedTrack);
            deletePart(audioPart);
        }
        if (resolvedTrack != null && !resolvedTrack.equals(mItem.audioTrack)) {
            mItem.audioTrack = resolvedTrack;
            mRegistry.notifyChanged();
        }
        if (audio != null) {
            MediaFormat firstByItag = findByItag(info.getAdaptiveFormats(), mItem.audioItag);
            NetPath.log("download audio resolve video=" + mItem.videoId + " itag=" + audio.getITag()
                    + " lang=" + audio.getLanguage() + " track=" + audio.getAudioTrackId()
                    + " wanted=" + mItem.audioTrack
                    + " firstByItag=" + (firstByItag != null ? firstByItag.getLanguage() : null));
        }
        mItem.videoLength = videoLength;
        mItem.audioLength = audioLength;
    }

    private static long lengthOfPart(File part) {
        return part.exists() ? part.length() : 0;
    }

    private static void deletePart(File part) {
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        //noinspection ResultOfMethodCallIgnored
        DownloadOptions.audioIdFile(part).delete();
    }

    @Nullable
    private static MediaFormat findByItag(@Nullable List<MediaFormat> formats, String itag) {
        if (formats == null) {
            return null;
        }
        for (MediaFormat format : formats) {
            if (itag.equals(format.getITag()) && format.getUrl() != null) {
                return format;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------------------
    // Publish
    // ---------------------------------------------------------------------------------

    private void publish(@Nullable File videoPart, @Nullable File audioPart) throws IOException {
        mItem.state = DownloadItem.STATE_PROCESSING;
        mRegistry.notifyChanged();
        mListener.onProgress(mItem);

        String extension = mItem.webm ? "webm" : mItem.isAudioOnly() ? "m4a" : "mp4";
        String fileName = DownloadOptions.fileNameFor(mItem.title, mItem.videoId, extension);
        String subfolder = mItem.playlistTitle != null
                ? DownloadOptions.folderNameFor(mItem.playlistTitle, mItem.playlistId) : null;
        DownloadStorage.Target target = mStorage.create(fileName, mItem.isAudioOnly(), mItem.webm, subfolder);
        MediaMuxer muxer = null;
        try {
            muxer = mStorage.openMuxer(target, mItem.webm);
            SponsorCuts cuts = MediaMuxHelper.cutsFor(videoPart, sponsorCuts());
            long durationMs = MediaMuxHelper.mux(videoPart, audioPart, muxer, cuts,
                    (timeUs, durationUs) -> !mItem.cancelRequested);
            muxer.release();
            muxer = null;
            if (!mItem.webm) {
                writeTags(target);
            }
            mStorage.commit(target);
            mItem.relativePath = target.relativePath;
            mItem.dirDocument = target.dirDocument != null ? target.dirDocument.toString() : null;
            saveSubtitles(target, fileName, cuts);
            mItem.durationMs = durationMs;
            mItem.outputUri = target.uri.toString();
            mItem.fileName = fileName;
            long size = mStorage.sizeOf(mItem.outputUri);
            if (size > 0) {
                mItem.bytesTotal = size;
                mItem.bytesDone = size;
            }
        } catch (IOException | RuntimeException e) {
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (RuntimeException ignored) {
                }
            }
            mStorage.abandon(target);
            if (mItem.cancelRequested) {
                throw new StreamFetcher.CancelledException();
            }
            throw e instanceof IOException ? (IOException) e : new IOException("mux failed", e);
        }
    }

    /**
     * The caption tracks this download asked for, as .srt files next to the video and in the
     * app's own folder. A video without them, or a track that fails, still makes a good download.
     */
    private void saveSubtitles(DownloadStorage.Target target, String fileName, SponsorCuts cuts) {
        mItem.subtitles = Collections.emptyList();
        if (mItem.isAudioOnly() || mItem.subtitleSpec == null || mItem.subtitleSpec.isEmpty()) {
            return;
        }
        List<SubtitleTrack> tracks;
        try {
            tracks = DownloadSubtitles.tracksOf(YouTubeMediaItemService.instance()
                    .getFormatInfoObserve(mItem.videoId).blockingFirst());
        } catch (RuntimeException e) {
            NetPath.log("download subtitles video=" + mItem.videoId + " none (" + e.getMessage() + ")");
            return;
        }
        mItem.subtitles = DownloadSubtitles.save(mContext, mItem, tracks, cuts::mapUs, mFetcher, mStorage, target,
                mStorage.displayName(target, fileName));
    }

    /**
     * The segments the player would skip (the categories set to skip, or to ask, in SponsorBlock
     * settings), when Settings > Downloads asks for them to be cut. No answer from SponsorBlock
     * means an uncut file, never a failed download.
     */
    private SponsorCuts sponsorCuts() {
        if (!DownloadPrefs.isCutSponsorsEnabled(mContext)) {
            return SponsorCuts.NONE;
        }
        SponsorBlockData data = SponsorBlockData.instance(mContext);
        if (!data.isSponsorBlockEnabled()) {
            return SponsorCuts.NONE;
        }
        Set<String> categories = new HashSet<>();
        for (String category : data.getAllCategories()) {
            int action = data.getAction(category);
            if (!SponsorSegment.CATEGORY_POI_HIGHLIGHT.equals(category)
                    && action != SponsorBlockData.ACTION_DO_NOTHING && action != SponsorBlockData.ACTION_UNDEFINED) {
                categories.add(category);
            }
        }
        if (categories.isEmpty()) {
            return SponsorCuts.NONE;
        }
        List<SponsorSegment> segments;
        try {
            segments = YouTubeMediaItemService.instance().getSponsorSegmentsObserve(mItem.videoId, categories).blockingFirst();
        } catch (RuntimeException e) {
            NetPath.log("download sponsor-cuts video=" + mItem.videoId + " none (" + e.getMessage() + ")");
            return SponsorCuts.NONE;
        }
        List<long[]> ranges = new ArrayList<>();
        if (segments != null) {
            for (SponsorSegment segment : segments) {
                if (SponsorSegment.ACTION_SKIP.equals(segment.getAction()) && categories.contains(segment.getCategory())) {
                    ranges.add(new long[]{segment.getStartMs() * 1000, segment.getEndMs() * 1000});
                }
            }
        }
        SponsorCuts cuts = SponsorCuts.of(ranges);
        NetPath.log("download sponsor-cuts video=" + mItem.videoId + " segments=" + ranges.size() + " cuts=" + cuts.count());
        return cuts;
    }

    /**
     * Title, channel, link and cover into the finished file, before it is published (the media
     * scan that runs on publish is what reads them). A file that can't be tagged is still a good
     * file, so nothing here fails the download.
     */
    private void writeTags(DownloadStorage.Target target) {
        Mp4Tags.Tags tags = new Mp4Tags.Tags();
        tags.title = mItem.title;
        tags.artist = mItem.author;
        tags.album = mItem.isAudioOnly() ? mItem.title : null;
        tags.comment = "https://youtu.be/" + mItem.videoId;
        tags.cover = coverBytes();

        ParcelFileDescriptor opened = null;
        try {
            FileDescriptor fd;
            if (target.pfd != null) {
                fd = target.pfd.getFileDescriptor();
            } else if (target.file != null) {
                opened = ParcelFileDescriptor.open(target.file, ParcelFileDescriptor.MODE_READ_WRITE);
                fd = opened.getFileDescriptor();
            } else {
                return;
            }
            boolean written = Mp4Tags.apply(new FdRandomAccess(fd), tags);
            NetPath.log("download tags video=" + mItem.videoId + " written=" + written
                    + " cover=" + (tags.cover != null ? tags.cover.length : 0));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "tagging failed, keeping the untagged file: " + e);
        } finally {
            if (opened != null) {
                try {
                    opened.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** The 1280x720 thumbnail when the video has one, else the card thumbnail already fetched. */
    @Nullable
    private byte[] coverBytes() {
        File maxRes = new File(DownloadRegistry.partsDir(mContext), mItem.id + ".cover.jpg");
        try {
            byte[] cover = CoverArt.encode(mFetcher.fetchSmall(CoverArt.maxResUrl(mItem.videoId), maxRes),
                    mItem.isAudioOnly());
            if (cover == null) {
                cover = CoverArt.encode(mItem.thumbPath != null ? new File(mItem.thumbPath) : null,
                        mItem.isAudioOnly());
            }
            return cover;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            maxRes.delete();
        }
    }

    /** One copy per video and kind: a re-download replaces the earlier file. */
    private void retirePreviousCopies() {
        for (DownloadItem other : mRegistry.items()) {
            if (other != mItem && other.isDone() && other.videoId.equals(mItem.videoId) && other.kind == mItem.kind) {
                mStorage.delete(other.outputUri);
                if (other.thumbPath != null) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(other.thumbPath).delete();
                }
                DownloadSubtitles.delete(mContext, other);
                mRegistry.remove(other);
            }
        }
    }

    private static void deleteParts(@Nullable File videoPart, @Nullable File audioPart) {
        if (videoPart != null) {
            //noinspection ResultOfMethodCallIgnored
            videoPart.delete();
        }
        if (audioPart != null) {
            //noinspection ResultOfMethodCallIgnored
            audioPart.delete();
            //noinspection ResultOfMethodCallIgnored
            DownloadOptions.audioIdFile(audioPart).delete();
        }
    }
}
