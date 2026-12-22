package com.newtube.mobile.ui.playlist;

import android.content.Context;
import android.view.View;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.service.SidebarService;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylists;
import com.liskovsoft.smartyoutubetv2.common.misc.PlaylistMenus;
import com.liskovsoft.smartyoutubetv2.common.misc.SavedPlaylistLinks;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.LocalPlaylistSheet;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.newtube.mobile.downloads.PlaylistDownload;
import com.newtube.mobile.downloads.PlaylistSource;
import com.newtube.mobile.downloads.PlaylistSync;
import com.newtube.mobile.ui.channel.PlaylistSort;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.disposables.Disposable;

/**
 * NEWTUBE(playlist-menu): the one menu for a playlist, wherever it is shown: a card (Home, search,
 * a channel, Playlists, Up next), its page, a playlist pinned to You, and the player's "Playing
 * from" card. {@link #rows} decides what it offers.
 *
 * <p>Save is the account's own "save playlist", or, signed out, a link kept on the phone
 * ({@link SavedPlaylistLinks}). It is not a download: that one is a button of its own where there
 * is room for it, and a row only on cards.</p>
 */
public final class PlaylistMenu {
    /** Where the menu was opened. */
    public enum Place {
        CARD,
        /** The playlist's own page, whose header has buttons for sorting and for removing watched videos. */
        PAGE,
        /** Browse's top bar, over Watch later or a playlist pinned to You: only this menu has those. */
        TAB,
        PLAYER
    }

    /** What the playlist is to whoever is using the phone. */
    @VisibleForTesting
    enum Kind {
        /** Someone's playlist, not saved. Also one whose owner couldn't be asked. */
        OTHER,
        /** Someone's playlist, saved to the account or (signed out) on the phone. */
        SAVED,
        /** Made by the signed-in account. */
        OWN,
        /** In the account's Playlists, but whether it made or saved it couldn't be asked. */
        LISTED,
        /** Watch later, Liked videos: always there, can't be renamed, shared or removed. */
        BUILT_IN,
        /** Made up by YouTube on the spot. */
        MIX,
        /** Kept on the phone. */
        LOCAL,
        /** The phone's own Watch later (signed out). */
        LOCAL_WATCH_LATER
    }

    @VisibleForTesting
    enum Row { PLAY_ALL, SHUFFLE, DOWNLOAD, SAVE, SAVED, OPEN, SHARE, PIN, SORT, REMOVE_WATCHED, RENAME, DELETE }

    /** What the screen that opened the menu does itself. Every method is optional. */
    public static class Host {
        /** Plays from the rows the screen already has; false: the menu loads the playlist. */
        public boolean play(boolean shuffle) {
            return false;
        }

        /** Before another screen opens over this one (the player docks its video). */
        public void onLeaving() {
        }

        /** Sorted on YouTube: the list has a new order. */
        public void onSorted() {
        }

        /** Watch later on Browse: clear the watched videos (it counts them and asks first). */
        public void onRemoveWatched() {
        }

        public void onRenamed(String title) {
        }

        /** No longer among the playlists pinned to You (deleted ones too). */
        public void onUnpinned() {
        }

        /** Deleted, or no longer in the list the card was in. */
        public void onRemoved() {
        }
    }

    @Nullable private static Disposable sLookup;
    @Nullable private static Disposable sPlay;

    private PlaylistMenu() {
    }

    /** Routes the shared card menu here for cards that stand for a playlist. */
    public static void install() {
        PlaylistMenus.setHandler((context, card, callback) -> {
            if (!isPlaylistCard(card)) {
                return false;
            }
            show(context, card, Place.CARD, new Host() {
                @Override
                public void onRemoved() {
                    if (callback != null) {
                        callback.onItemAction(card, VideoMenuCallback.ACTION_REMOVE);
                    }
                }
            });
            return true;
        });
    }

    /**
     * A card for a whole playlist or mix, not one video. A mix's card also carries its first video,
     * and an ordinary video may carry a hidden radio ("RD..."): only the mix has a word for a badge
     * where a video has its length.
     */
    @VisibleForTesting
    static boolean isPlaylistCard(@Nullable Video card) {
        String id = card != null ? card.getCardPlaylistId() : null;
        if (id == null || card.belongsToPlaybackQueue()) {
            return false;
        }
        if (card.videoId == null || card.itemType == MediaItem.TYPE_PLAYLIST) {
            return true;
        }
        return Video.isMixId(id) && card.isMix() && !card.isUpcoming && !card.isShorts;
    }

    /** What the playlist is, from what is known about it. {@code account} null: signed out. */
    @VisibleForTesting
    static Kind kindOf(@NonNull String playlistId, @Nullable AccountPlaylists.Lists account, boolean savedOnPhone,
                       boolean cardOfPlaylistsSection) {
        if (PlaylistSource.LOCAL_WATCH_LATER.equals(playlistId)) {
            return Kind.LOCAL_WATCH_LATER;
        }
        if (LocalPlaylists.isLocalId(playlistId)) {
            return Kind.LOCAL;
        }
        if (Video.isMixId(playlistId)) {
            return Kind.MIX;
        }
        if (isBuiltIn(playlistId)) {
            return Kind.BUILT_IN;
        }
        if (account == null) {
            return savedOnPhone ? Kind.SAVED : Kind.OTHER;
        }
        if (account.own.contains(playlistId)) {
            return Kind.OWN;
        }
        if (account.listed.contains(playlistId) || cardOfPlaylistsSection) {
            return account.ownKnown ? Kind.SAVED : Kind.LISTED;
        }
        return Kind.OTHER;
    }

    /** WL, LL, LM. */
    private static boolean isBuiltIn(@NonNull String playlistId) {
        return playlistId.length() < 5;
    }

    @VisibleForTesting
    static List<Row> rows(@NonNull Kind kind, @NonNull Place place, boolean isWatchLater) {
        List<Row> rows = new ArrayList<>();
        rows.add(Row.PLAY_ALL);
        rows.add(Row.SHUFFLE);
        if (place == Place.CARD && kind != Kind.MIX) {
            rows.add(Row.DOWNLOAD);
        }
        if (kind == Kind.OTHER) {
            rows.add(Row.SAVE);
        } else if (kind == Kind.SAVED) {
            rows.add(Row.SAVED);
        }
        if (place == Place.PLAYER) {
            rows.add(Row.OPEN);
        }
        boolean onYouTube = kind == Kind.OTHER || kind == Kind.SAVED || kind == Kind.OWN || kind == Kind.LISTED;
        if (onYouTube || kind == Kind.MIX) {
            rows.add(Row.SHARE);
        }
        // Watch later has its tab already, and that tab is a pin: Unpin here would take it away.
        if (onYouTube || (kind == Kind.BUILT_IN && !isWatchLater)) {
            rows.add(Row.PIN);
        }
        // The phone's own Watch later has no YouTube order to set.
        if (kind == Kind.OWN || (place == Place.TAB && isWatchLater && kind == Kind.BUILT_IN)) {
            rows.add(Row.SORT);
        }
        if (place == Place.TAB && (isWatchLater || kind == Kind.LOCAL_WATCH_LATER)) {
            rows.add(Row.REMOVE_WATCHED);
        }
        if (kind == Kind.OWN || kind == Kind.LOCAL) {
            rows.add(Row.RENAME);
            rows.add(Row.DELETE);
        }
        return rows;
    }

    public static void show(@NonNull Context context, @Nullable Video card, @NonNull Place place, @NonNull Host host) {
        String id = card != null ? card.getCardPlaylistId() : null;
        if (id == null) {
            return;
        }
        RxHelper.disposeActions(sLookup);
        boolean phoneOnly = LocalPlaylists.isLocalId(id) || Video.isMixId(id) || isBuiltIn(id);
        if (phoneOnly || !isSigned()) {
            present(context, card, id, place, host,
                    kindOf(id, null, SavedPlaylistLinks.instance(context).contains(id), false));
            return;
        }
        sLookup = AccountPlaylists.lookup().subscribe(account -> present(context, card, id, place, host,
                kindOf(id, account, false, card.belongsToUserPlaylists())));
    }

    private static void present(Context context, Video card, String id, Place place, Host host, Kind kind) {
        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        for (Row row : rows(kind, place, "WL".equals(id))) {
            switch (row) {
                case PLAY_ALL:
                    add(dialog, "play_video", context.getString(R.string.mobile_playlist_play_all),
                            true, () -> play(context, card, host, false));
                    break;
                case SHUFFLE:
                    add(dialog, "shuffle", context.getString(R.string.mobile_playlist_shuffle),
                            true, () -> play(context, card, host, true));
                    break;
                case DOWNLOAD:
                    add(dialog, "download", context.getString(R.string.dialog_download_playlist),
                            true, () -> download(context, card));
                    break;
                case SAVE:
                    add(dialog, "save_playlist", context.getString(R.string.mobile_playlist_menu_save),
                            true, () -> save(context, card, id, true));
                    break;
                case SAVED:
                    add(dialog, "saved_playlist", context.getString(R.string.mobile_playlist_menu_saved),
                            true, () -> unsave(context, card, id, host, true));
                    break;
                case OPEN:
                    add(dialog, "open_playlist", context.getString(R.string.open_playlist), true, () -> {
                        host.onLeaving();
                        ChannelUploadsPresenter.instance(context).openChannel(bare(card, id));
                    });
                    break;
                case SHARE:
                    add(dialog, "share", context.getString(R.string.share_link),
                            true, () -> Utils.displaySharePlaylistDialog(context, id));
                    break;
                case PIN: {
                    Video pinned = findPinned(context, id);
                    add(dialog, "pin_sidebar", context.getString(pinned != null
                                    ? R.string.unpin_from_sidebar : R.string.pin_unpin_from_sidebar),
                            true, () -> togglePin(context, card, id, host));
                    break;
                }
                case SORT:
                    // Opens over this menu, so Back returns to it; it closes both when an order is picked.
                    add(dialog, "playlist_order", context.getString(R.string.mobile_playlist_sort),
                            false, () -> PlaylistSort.show(context, id, host::onSorted));
                    break;
                case REMOVE_WATCHED:
                    add(dialog, "remove_from_playlist", context.getString(R.string.mobile_watched_watch_later_button),
                            true, host::onRemoveWatched);
                    break;
                case RENAME:
                    add(dialog, "rename_playlist", context.getString(R.string.rename_playlist),
                            true, () -> rename(context, card, id, host));
                    break;
                case DELETE:
                    add(dialog, "delete_playlist", context.getString(R.string.local_playlist_delete),
                            false, () -> askDelete(context, card, id, host));
                    break;
            }
        }
        dialog.showDialog(card.getTitle());
    }

    private static void add(AppDialogPresenter dialog, String iconKey, String label, boolean closes, Runnable action) {
        String previous = dialog.setIconKey(iconKey);
        dialog.appendSingleButton(UiOptionItem.from(label, option -> {
            if (closes) {
                dialog.closeDialog();
            }
            action.run();
        }));
        dialog.setIconKey(previous);
    }

    // ---------------------------------------------------------------------------------------------
    // Buttons that sit next to a playlist (the page's top bar, the player card, Browse's top bar)
    // ---------------------------------------------------------------------------------------------

    /** Mixes are made up by YouTube as they play: there is no fixed list to download. */
    public static boolean canDownload(@Nullable Video playlist) {
        return playlist != null && playlist.getCardPlaylistId() != null
                && !Video.isMixId(playlist.getCardPlaylistId());
    }

    /** The whole playlist, or - while it is kept in sync - the sync sheet (check now, stop, download again). */
    public static void download(@NonNull Context context, @NonNull Video playlist) {
        if (PlaylistSync.isSynced(context, PlaylistDownload.playlistIdOf(playlist))) {
            PlaylistDownload.showSynced(context, playlist);
        } else {
            PlaylistDownload.show(context, playlist);
        }
    }

    /** Shows or hides a Download button next to {@code playlist}; it has a check while kept in sync. */
    public static void bindDownloadButton(@NonNull ImageButton button, @Nullable Video playlist) {
        boolean shown = canDownload(playlist);
        button.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (shown) {
            boolean synced = PlaylistSync.isSynced(button.getContext(), PlaylistDownload.playlistIdOf(playlist));
            button.setImageResource(synced ? R.drawable.ic_watch_downloaded : R.drawable.ic_watch_download);
            button.setContentDescription(button.getContext().getString(synced
                    ? R.string.mobile_download_playlist_synced : R.string.mobile_download_playlist_button));
        }
    }

    /** A card that is only the playlist, without the page keys and videos of where it was found. */
    public static Video bare(@NonNull Video card, @NonNull String playlistId) {
        Video playlist = new Video();
        playlist.playlistId = playlistId;
        playlist.title = card.getTitle();
        playlist.secondTitle = card.getSecondTitle();
        playlist.author = card.author;
        playlist.badge = card.badge;
        playlist.cardImageUrl = card.getCardImageUrl();
        playlist.bgImageUrl = card.bgImageUrl;
        playlist.itemType = MediaItem.TYPE_PLAYLIST;
        return playlist;
    }

    // ---------------------------------------------------------------------------------------------
    // Actions
    // ---------------------------------------------------------------------------------------------

    private static void play(Context context, Video card, Host host, boolean shuffle) {
        if (host.play(shuffle)) {
            return;
        }
        RxHelper.disposeActions(sPlay);
        sPlay = PlaylistPlay.start(context, card, shuffle);
    }

    private static void save(Context context, Video card, String id, boolean offerUndo) {
        if (!isSigned()) {
            SavedPlaylistLinks.instance(context).add(card);
            onSaved(context, card, id, offerUndo);
            return;
        }
        AccountPlaylists.save(id).subscribe(() -> onSaved(context, card, id, offerUndo),
                error -> MobileSnackbar.show(context, R.string.mobile_playlist_save_failed));
    }

    private static void onSaved(Context context, Video card, String id, boolean offerUndo) {
        onPlaylistsChanged(context);
        MobileSnackbar.show(context, context.getString(R.string.mobile_playlist_saved),
                offerUndo ? context.getString(R.string.mobile_undo) : null,
                offerUndo ? () -> unsave(context, card, id, new Host(), false) : null);
    }

    private static void unsave(Context context, Video card, String id, Host host, boolean offerUndo) {
        // The card goes only from the list of saved playlists: on Home it is still a playlist.
        Runnable done = () -> {
            if (card.belongsToUserPlaylists()) {
                host.onRemoved();
            }
            onPlaylistsChanged(context);
            MobileSnackbar.show(context, context.getString(R.string.mobile_playlist_unsaved),
                    offerUndo ? context.getString(R.string.mobile_undo) : null,
                    offerUndo ? () -> save(context, card, id, false) : null);
        };
        if (!isSigned()) {
            SavedPlaylistLinks.instance(context).remove(id);
            done.run();
            return;
        }
        AccountPlaylists.unsave(id).subscribe(done::run,
                error -> MobileSnackbar.show(context, R.string.mobile_playlist_unsave_failed));
    }

    private static void rename(Context context, Video card, String id, Host host) {
        if (LocalPlaylists.isLocalId(id)) {
            LocalPlaylistSheet.showRenameDialog(context, card, () -> onRenamed(context, card.title, host));
            return;
        }
        SimpleEditDialog.show(context, context.getString(R.string.rename_playlist), card.getTitle(), newValue -> {
            String title = newValue != null ? newValue.trim() : "";
            if (title.isEmpty()) {
                return false;
            }
            RxHelper.execute(YouTubeMediaItemService.instance().renamePlaylistObserve(id, title),
                    error -> MobileSnackbar.show(context, R.string.mobile_playlist_rename_failed),
                    () -> {
                        card.title = title;
                        Video pinned = findPinned(context, id);
                        if (pinned != null) {
                            pinned.title = title;
                            BrowsePresenter.instance(context).renameSection(pinned);
                        }
                        onRenamed(context, title, host);
                    });
            return true;
        });
    }

    private static void onRenamed(Context context, String title, Host host) {
        host.onRenamed(title);
        onPlaylistsChanged(context);
    }

    private static void askDelete(Context context, Video card, String id, Host host) {
        String title = card.getTitle();
        AppDialogUtil.showConfirmationDialog(context, context.getString(R.string.local_playlist_delete_confirm, title), () -> {
            AppDialogPresenter.instance(context).closeDialog();
            Runnable done = () -> {
                Video pinned = findPinned(context, id);
                if (pinned != null) {
                    BrowsePresenter.instance(context).unpinItem(pinned);
                    host.onUnpinned();
                }
                host.onRemoved();
                onPlaylistsChanged(context);
                MobileSnackbar.show(context, context.getString(R.string.local_playlist_deleted, title), null, null);
            };
            if (LocalPlaylists.isLocalId(id)) {
                LocalPlaylists.instance(context).delete(id);
                done.run();
                return;
            }
            AccountPlaylists.delete(id).subscribe(done::run,
                    error -> MobileSnackbar.show(context, R.string.mobile_playlist_delete_failed));
        });
    }

    private static void togglePin(Context context, Video card, String id, Host host) {
        BrowsePresenter browse = BrowsePresenter.instance(context);
        Video pinned = findPinned(context, id);
        if (pinned != null) {
            browse.unpinItem(pinned);
            host.onUnpinned();
        } else {
            Video section = bare(card, id);
            browse.pinItem(section);
            if (findPinned(context, id) == null) {
                // No Browse screen attached (pinItem needs one): store the pin, it shows when it opens.
                SidebarService.instance(context).addPinnedItem(section);
            }
        }
        MobileSnackbar.show(context, pinned != null ? R.string.unpinned_from_sidebar : R.string.pinned_to_sidebar);
    }

    /** By its id: the card in hand rarely equals the pinned one, which was made from another screen's. */
    @Nullable
    private static Video findPinned(Context context, String playlistId) {
        for (Video pinned : SidebarService.instance(context).getPinnedItems()) {
            if (pinned != null && playlistId.equals(pinned.getCardPlaylistId())) {
                return pinned;
            }
        }
        return null;
    }

    /** The Playlists section and the pinned ones ask again; at once if Playlists is the one showing. */
    private static void onPlaylistsChanged(Context context) {
        BrowsePresenter browse = BrowsePresenter.instance(context);
        browse.onPlaylistEdited();
        if (browse.isPlaylistsSection()) {
            browse.refresh(false);
        }
    }

    private static boolean isSigned() {
        return YouTubeSignInService.instance().isSigned();
    }
}
