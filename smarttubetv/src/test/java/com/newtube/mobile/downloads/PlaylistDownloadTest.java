package com.newtube.mobile.downloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** NEWTUBE(playlist-download): queuing a playlist, keeping it in sync, and the saved entries. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlaylistDownloadTest {
    @Test
    public void aPendingItemResolvesLaterAndSurvivesARestart() throws Exception {
        DownloadItem item = DownloadItem.pending("abc", "Title", "Channel", "https://i.ytimg.com/x.jpg", 720, 61_000);
        item.playlistId = "PL1";
        item.playlistTitle = "Lo-fi";
        item.batchId = "batch";
        assertTrue(item.needsResolve());
        assertEquals(DownloadOption.KIND_VIDEO, item.kind);

        DownloadItem back = DownloadItem.fromJson(new JSONObject(item.toJson().toString()));
        assertTrue(back.needsResolve());
        assertEquals(720, back.targetQuality);
        assertEquals("PL1", back.playlistId);
        assertEquals("Lo-fi", back.playlistTitle);
        assertEquals("batch", back.batchId);
        assertEquals(61_000, back.durationMs);

        back.videoItag = "136";
        assertFalse(back.needsResolve());
    }

    @Test
    public void audioOnlyPlaylistItemsAreAudioFromTheStart() {
        DownloadItem item = DownloadItem.pending("abc", "Title", null, null, DownloadOptions.QUALITY_AUDIO, 0);
        assertTrue(item.isAudioOnly());
        assertTrue(item.needsResolve());
    }

    @Test
    public void entriesSavedBeforePlaylistsLoadAsSingleDownloads() throws Exception {
        JSONObject old = new JSONObject()
                .put("id", "1").put("videoId", "abc").put("title", "T").put("kind", DownloadOption.KIND_VIDEO)
                .put("videoItag", "137").put("audioItag", "140").put("state", DownloadItem.STATE_DONE);
        DownloadItem item = DownloadItem.fromJson(old);
        assertFalse(item.needsResolve());
        assertFalse(item.isFromPlaylist());
        assertEquals(-1, item.targetQuality);
        assertNull(item.batchId);
    }

    @Test
    public void liveAndUpcomingVideosAreLeftOut() {
        Video live = video("live");
        live.isLive = true;
        Video upcoming = video("soon");
        upcoming.isUpcoming = true;
        Video noId = new Video();

        List<Video> playable = PlaylistDownload.playable(Arrays.asList(video("a"), live, upcoming, noId, video("b")));

        assertEquals(2, playable.size());
        assertEquals("a", playable.get(0).videoId);
        assertEquals("b", playable.get(1).videoId);
    }

    @Test
    public void syncQueuesOnlyVideosItHasNeverSeen() {
        Set<String> known = new LinkedHashSet<>(Arrays.asList("a", "b"));
        List<Video> fresh = PlaylistSync.newVideos(Arrays.asList(video("a"), video("c"), video("b"), video("d")), known);
        assertEquals(2, fresh.size());
        assertEquals("c", fresh.get(0).videoId);
        assertEquals("d", fresh.get(1).videoId);
    }

    @Test
    public void syncHistoryKeepsTheNewestIds() {
        Set<String> known = new LinkedHashSet<>(Arrays.asList("1", "2", "3", "4", "5"));
        PlaylistSync.trim(known, 3);
        assertEquals(Arrays.asList("3", "4", "5"), Arrays.asList(known.toArray(new String[0])));
    }

    @Test
    public void searchResultPlaylistsAreKnownByTheirBrowseId() {
        Video card = new Video();
        card.channelId = "VLPLabc";
        assertEquals("PLabc", PlaylistDownload.playlistIdOf(card));

        Video playlist = new Video();
        playlist.playlistId = "PLxyz";
        assertEquals("PLxyz", PlaylistDownload.playlistIdOf(playlist));

        Video channel = new Video();
        channel.channelId = "UCabc";
        assertNull(PlaylistDownload.playlistIdOf(channel));
    }

    private static Video video(String id) {
        Video video = new Video();
        video.videoId = id;
        return video;
    }
}
