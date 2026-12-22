package com.newtube.mobile.downloads;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.subgen.SttCatalog;
import com.newtube.mobile.subgen.SubgenJobs;
import com.newtube.mobile.subgen.SubgenText;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Subtitles made on the phone for a finished download whose video has none on YouTube
 * (Settings > Downloads > Subtitles > "Generate subtitles on the phone"). The download asks for it
 * ({@link DownloadItem#generateLanguage}, set by the picker); once the file is published the job
 * queues behind any running generation, reads the audio from the downloaded file, and writes
 * {@code <video>.<language>.srt} next to it plus the app's own copy, like downloaded captions.
 */
public final class DownloadSubgen {
    private static final String TAG = DownloadSubgen.class.getSimpleName();

    private DownloadSubgen() {
    }

    /** After a download finished: queue its generated subtitles if it asked for them and saved none. */
    static void startIfWanted(Context context, DownloadItem item) {
        String language = item.generateLanguage;
        if (language == null || item.isAudioOnly() || !item.subtitles.isEmpty() || item.outputUri == null) {
            return;
        }
        SttCatalog.Model model = SttCatalog.forLanguage(language);
        if (model == null) {
            return;
        }
        NetPath.log("download subgen queued video=" + item.videoId + " lang=" + language);
        SubgenJobs.enqueueForDownload(context, item.videoId, item.title, model, item.id, item.outputUri);
    }

    /** The job finished: the subtitles go next to the downloaded video, and into the item. */
    public static void attach(Context context, String itemId, String language, String srt) {
        DownloadRegistry registry = DownloadRegistry.instance(context);
        DownloadItem item = registry.find(itemId);
        if (item == null || !item.isDone() || srt.isEmpty()) {
            return; // deleted while the job ran
        }
        DownloadStorage storage = new DownloadStorage(context);
        DownloadStorage.Target video = storage.existing(item);
        byte[] bytes = srt.getBytes(StandardCharsets.UTF_8);
        File copy = new File(DownloadRegistry.dir(context), item.id + "." + language + ".generated.srt");
        try (OutputStream out = new FileOutputStream(copy)) {
            out.write(bytes);
        } catch (IOException e) {
            Log.w(TAG, "generated subtitles not saved: " + e);
            return;
        }
        Uri sidecar = video != null ? storage.writeSidecar(video, sidecarName(storage, video, item, language),
                DownloadSubtitles.MIME, bytes) : null;
        List<DownloadSubtitles.Saved> saved = new ArrayList<>(item.subtitles);
        saved.add(new DownloadSubtitles.Saved(language,
                context.getString(R.string.subgen_track_label, SubgenText.language(language)),
                copy.getAbsolutePath(), sidecar != null ? sidecar.toString() : null));
        item.subtitles = saved;
        item.generateLanguage = null;
        registry.notifyChanged();
        NetPath.log("download subgen saved video=" + item.videoId + " lang=" + language
                + " bytes=" + bytes.length + " sidecar=" + (sidecar != null));
    }

    private static String sidecarName(DownloadStorage storage, DownloadStorage.Target video, DownloadItem item,
                                       String language) {
        String name = item.fileName != null ? storage.displayName(video, item.fileName) : item.videoId;
        return baseName(name) + "." + language + ".srt";
    }

    /** "Clip.mp4" -> "Clip". */
    static String baseName(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return "video";
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
