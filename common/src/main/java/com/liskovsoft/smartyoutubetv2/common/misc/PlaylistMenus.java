package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;

/**
 * NEWTUBE(playlist-menu): the seam between the shared card menu and the phone's playlist menu
 * (Play all, Shuffle, Save, Share...). The phone installs a handler, like {@link VideoDownloads};
 * a card that stands for a playlist or a mix goes to it instead of the video menu.
 */
public final class PlaylistMenus {
    public interface Handler {
        /** Shows the menu for {@code card}; false when it isn't a playlist's card. */
        boolean show(Context context, Video card, @Nullable VideoMenuCallback callback);
    }

    private static volatile Handler sHandler;

    private PlaylistMenus() {
    }

    public static void setHandler(@Nullable Handler handler) {
        sHandler = handler;
    }

    public static boolean show(Context context, @Nullable Video card, @Nullable VideoMenuCallback callback) {
        Handler handler = sHandler;
        return handler != null && context != null && card != null && handler.show(context, card, callback);
    }
}
