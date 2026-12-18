package com.newtube.mobile.ui.channel;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylists;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.util.ArrayList;
import java.util.List;

/**
 * NEWTUBE(playlist-sort): the playlist page's Sort button. These are YouTube's own orders for a
 * playlist (the "Sort by" its web page offers on playlists you made), set on the account through
 * the edit-playlist call, not a sort of the cards on the phone: the new order holds on every
 * device and in what plays next. YouTube refuses it for a playlist someone else made, and the
 * signed-out API offers no sort at all, so the button only shows for a signed-in account's
 * playlists and the refusal is said plainly.
 *
 * <p>YouTube doesn't report a playlist's current order, so the tick is the last order picked here
 * ({@link GeneralData#getPlaylistOrder}), none before that.</p>
 */
public final class PlaylistSort {
    private static final String MIX_PREFIX = "RD";

    private static final int[][] ORDERS = {
            {R.string.mobile_playlist_sort_added_newest, MediaItemService.PLAYLIST_ORDER_ADDED_DATE_NEWER_FIRST},
            {R.string.mobile_playlist_sort_added_oldest, MediaItemService.PLAYLIST_ORDER_ADDED_DATE_OLDER_FIRST},
            {R.string.mobile_playlist_sort_popular, MediaItemService.PLAYLIST_ORDER_POPULARITY},
            {R.string.mobile_playlist_sort_published_newest, MediaItemService.PLAYLIST_ORDER_PUBLISHED_DATE_NEWER_FIRST},
            {R.string.mobile_playlist_sort_published_oldest, MediaItemService.PLAYLIST_ORDER_PUBLISHED_DATE_OLDER_FIRST},
    };

    private PlaylistSort() {
    }

    /** A playlist on the signed-in account: not a phone playlist, not a mix (generated, never editable). */
    public static boolean canSort(@Nullable String playlistId) {
        return playlistId != null
                && !LocalPlaylists.isLocalId(playlistId)
                && !playlistId.startsWith(MIX_PREFIX)
                && YouTubeSignInService.instance().isSigned();
    }

    public static boolean canSort(@Nullable Video playlist) {
        return playlist != null && canSort(playlist.getPlaylistId());
    }

    /** @param onSorted runs once YouTube took the new order: reload the list from the top */
    public static void show(Context context, String playlistId, Runnable onSorted) {
        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        GeneralData generalData = GeneralData.instance(context);
        int current = generalData.getPlaylistOrder(playlistId);

        List<OptionItem> options = new ArrayList<>();
        for (int[] order : ORDERS) {
            String label = context.getString(order[0]);
            options.add(UiOptionItem.from(label, optionItem -> {
                if (!optionItem.isSelected()) {
                    return;
                }
                dialog.closeDialog();
                apply(context, playlistId, order[1], label, onSorted);
            }, current == order[1]));
        }

        dialog.appendRadioCategory(context.getString(R.string.mobile_playlist_sort_title), options);
        dialog.showDialog(context.getString(R.string.mobile_playlist_sort_title)
                + "\n" + context.getString(R.string.mobile_playlist_sort_note));
    }

    private static void apply(Context context, String playlistId, int order, String label, Runnable onSorted) {
        Context app = context.getApplicationContext();
        RxHelper.execute(
                YouTubeMediaItemService.instance().setPlaylistOrderObserve(playlistId, order),
                error -> MobileSnackbar.show(app, R.string.mobile_playlist_sort_refused),
                () -> {
                    GeneralData.instance(app).setPlaylistOrder(playlistId, order);
                    // Pinned playlists (the Watch later tab) refetch instead of repainting their snapshot.
                    BrowsePresenter.instance(app).onPlaylistEdited();
                    MobileSnackbar.show(app, app.getString(R.string.mobile_playlist_sorted, label), null, null);
                    onSorted.run();
                });
    }
}
