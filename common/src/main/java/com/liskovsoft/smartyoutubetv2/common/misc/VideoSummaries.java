package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

/**
 * NEWTUBE(summary): the seam between the shared card menu and the phone-only AI summaries, the same
 * shape as {@link VideoDownloads}. The application installs a {@link Handler} at startup; the menu
 * offers "Summarize" only while one is installed and the person has switched summaries on, so the
 * shared layer never references the phone classes.
 */
public final class VideoSummaries {
    public interface Handler {
        /** Summaries switched on in Settings (they start off). */
        boolean isEnabled();

        /** Shows the short summary of {@code video} over the screen the menu was opened from. */
        void requestSummary(Context context, Video video);
    }

    @Nullable
    private static Handler sHandler;

    private VideoSummaries() {
    }

    public static void setHandler(@Nullable Handler handler) {
        sHandler = handler;
    }

    /** True for an ordinary, finished video while summaries are on: live streams have no captions yet. */
    public static boolean canSummarize(@Nullable Video video) {
        Handler handler = sHandler;
        return handler != null && handler.isEnabled() && video != null && video.hasVideo()
                && !video.isLive && !video.isUpcoming && !video.isLocal();
    }

    public static void request(@Nullable Context context, @Nullable Video video) {
        Handler handler = sHandler;
        if (handler != null && context != null && video != null) {
            handler.requestSummary(context, video);
        }
    }
}
