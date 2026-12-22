package com.newtube.mobile.ui.playlist;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.LocalPlaylists;
import com.newtube.mobile.downloads.PlaylistSource;
import com.newtube.mobile.ui.playlist.PlaylistMenu.Kind;
import com.newtube.mobile.ui.playlist.PlaylistMenu.Place;
import com.newtube.mobile.ui.playlist.PlaylistMenu.Row;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/** NEWTUBE(playlist-menu): which cards get the playlist menu, whose playlist it is, and its rows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlaylistMenuTest {
    private static final String ID = "PLsomeone";

    private static List<Row> rows(Kind kind, Place place) {
        return PlaylistMenu.rows(kind, place, false);
    }

    private static AccountPlaylists.Lists account(boolean ownKnown, String own, String... listed) {
        return new AccountPlaylists.Lists(ownKnown,
                own != null ? Collections.singleton(own) : Collections.emptySet(), new HashSet<>(Arrays.asList(listed)));
    }

    @Test
    public void someonesPlaylist() {
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.SAVE, Row.SHARE, Row.PIN),
                rows(Kind.OTHER, Place.PAGE));
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.SAVED, Row.OPEN, Row.SHARE, Row.PIN),
                rows(Kind.SAVED, Place.PLAYER));
    }

    @Test
    public void downloadIsARowOnlyOnCards() {
        for (Kind kind : Kind.values()) {
            assertEquals(kind != Kind.MIX, rows(kind, Place.CARD).contains(Row.DOWNLOAD));
            assertFalse(rows(kind, Place.PAGE).contains(Row.DOWNLOAD));
            assertFalse(rows(kind, Place.PLAYER).contains(Row.DOWNLOAD));
        }
    }

    @Test
    public void ownPlaylistsAreManagedNotSaved() {
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.SHARE, Row.PIN, Row.SORT, Row.RENAME, Row.DELETE),
                rows(Kind.OWN, Place.PAGE));
    }

    @Test
    public void onlyTheAccountsOwnAndThePhonesPlaylistsCanBeDeleted() {
        for (Kind kind : Kind.values()) {
            assertEquals(kind == Kind.OWN || kind == Kind.LOCAL, rows(kind, Place.CARD).contains(Row.DELETE));
        }
    }

    @Test
    public void mixesOnlyPlayAndShare() {
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.SHARE), rows(Kind.MIX, Place.CARD));
        Video mix = new Video();
        mix.playlistId = "RDabc";
        assertFalse(PlaylistMenu.canDownload(mix));
    }

    @Test
    public void watchLaterCannotBeUnpinnedFromItsOwnTab() {
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE), PlaylistMenu.rows(Kind.BUILT_IN, Place.PAGE, true));
        assertTrue(PlaylistMenu.rows(Kind.BUILT_IN, Place.PAGE, false).contains(Row.PIN)); // Liked videos
        // Browse's top bar has no room for Sort and Remove watched: they are in the menu there.
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.SORT, Row.REMOVE_WATCHED),
                PlaylistMenu.rows(Kind.BUILT_IN, Place.TAB, true));
        assertEquals(Arrays.asList(Row.PLAY_ALL, Row.SHUFFLE, Row.REMOVE_WATCHED),
                PlaylistMenu.rows(Kind.LOCAL_WATCH_LATER, Place.TAB, false));
        assertFalse(PlaylistMenu.rows(Kind.BUILT_IN, Place.TAB, false).contains(Row.SORT)); // Liked videos
        assertEquals(rows(Kind.OWN, Place.PAGE), rows(Kind.OWN, Place.TAB));
    }

    @Test
    public void whoseItIs() {
        assertEquals(Kind.OTHER, PlaylistMenu.kindOf(ID, null, false, false));
        assertEquals(Kind.SAVED, PlaylistMenu.kindOf(ID, null, true, false));
        assertEquals(Kind.OTHER, PlaylistMenu.kindOf(ID, account(true, "PLmine", "PLmine"), false, false));
        assertEquals(Kind.OWN, PlaylistMenu.kindOf(ID, account(true, ID, ID), false, true));
        assertEquals(Kind.SAVED, PlaylistMenu.kindOf(ID, account(true, "PLmine", ID), false, false));
        assertEquals(Kind.BUILT_IN, PlaylistMenu.kindOf("LL", account(true, "PLmine", "LL"), false, true));
        assertEquals(Kind.MIX, PlaylistMenu.kindOf("RDabc", null, false, false));
        assertEquals(Kind.LOCAL, PlaylistMenu.kindOf(LocalPlaylists.ID_PREFIX + "1", null, false, false));
        assertEquals(Kind.LOCAL_WATCH_LATER,
                PlaylistMenu.kindOf(PlaylistSource.LOCAL_WATCH_LATER, null, false, false));
    }

    /** Taking a playlist off the account deletes it for good when the account made it. */
    @Test
    public void aPlaylistThatMayBeTheAccountsOwnIsNeverOfferedForRemoval() {
        Kind kind = PlaylistMenu.kindOf(ID, account(false, null, ID), false, true);
        assertEquals(Kind.LISTED, kind);
        assertFalse(rows(kind, Place.CARD).contains(Row.SAVED));
        assertFalse(rows(kind, Place.CARD).contains(Row.SAVE));
        assertFalse(rows(kind, Place.CARD).contains(Row.DELETE));
    }

    @Test
    public void ownPlaylistsAreKnownOnlyFromYouTubesOwnAnswer() {
        AccountPlaylists.Lists lists = AccountPlaylists.ownOf(Arrays.asList(info("WL"), info("PLmine")));
        assertTrue(lists.ownKnown);
        assertTrue(lists.own.contains("PLmine"));
        assertFalse(AccountPlaylists.ownOf(null).ownKnown);
        assertFalse(AccountPlaylists.ownOf(Collections.singletonList(info("PLcached"))).ownKnown);
    }

    @Test
    public void playlistAndMixCardsGetTheMenu() {
        Video search = new Video();
        search.channelId = "VLPLabc";
        assertTrue(PlaylistMenu.isPlaylistCard(search));

        Video playlist = new Video();
        playlist.playlistId = ID;
        playlist.itemType = MediaItem.TYPE_PLAYLIST;
        assertTrue(PlaylistMenu.isPlaylistCard(playlist));

        Video mix = video("RDabc", "Mix");
        assertTrue(PlaylistMenu.isPlaylistCard(mix));
    }

    @Test
    public void videosKeepTheirOwnMenu() {
        assertFalse(PlaylistMenu.isPlaylistCard(null));
        assertFalse(PlaylistMenu.isPlaylistCard(video(null, "3:20")));
        assertFalse(PlaylistMenu.isPlaylistCard(video(ID, "3:20"))); // a row of a playlist
        assertFalse(PlaylistMenu.isPlaylistCard(video("RDabc", "3:20"))); // a video with a hidden radio
        Video live = video("RDabc", "LIVE");
        live.isLive = true;
        assertFalse(PlaylistMenu.isPlaylistCard(live));
        Video channel = new Video();
        channel.channelId = "UCabc";
        assertFalse(PlaylistMenu.isPlaylistCard(channel));
    }

    @Test
    public void theFirstVideoPlaysInItsPlaylist() {
        Video row = video(null, "3:20");
        assertEquals(ID, PlaylistPlay.inPlaylist(row, ID).playlistId);
        assertNull(row.playlistId); // a copy: the list on screen keeps its own
        Video inIt = video(ID, "3:20");
        assertTrue(inIt == PlaylistPlay.inPlaylist(inIt, ID));
    }

    private static Video video(String playlistId, String badge) {
        Video video = new Video();
        video.videoId = "abc";
        video.channelId = "UCabc";
        video.playlistId = playlistId;
        video.badge = badge;
        return video;
    }

    private static PlaylistInfo info(String id) {
        return new PlaylistInfo() {
            @Override public String getTitle() { return id; }
            @Override public String getPlaylistId() { return id; }
            @Override public boolean isSelected() { return false; }
            @Override public int getSize() { return 0; }
            @Override public int getCurrentIndex() { return 0; }
        };
    }
}
