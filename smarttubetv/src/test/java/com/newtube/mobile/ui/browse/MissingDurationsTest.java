package com.newtube.mobile.ui.browse;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Trello "Video time doesnt always show": Home's "Previews for you" carousel tiles come without a
 * length (Galaxy S23 log, 2026-12-17). Cards take it from the same video elsewhere, or look it up.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MissingDurationsTest {
    private final List<String> mAsked = new ArrayList<>();
    private final Map<String, MissingDurations.Found> mPending = new HashMap<>();
    private final Map<String, String> mFilledLater = new HashMap<>();
    private final MissingDurations mDurations = new MissingDurations((videoId, found) -> {
        mAsked.add(videoId);
        mPending.put(videoId, found);
    });

    private static Video card(String videoId, String badge) {
        Video video = new Video();
        video.videoId = videoId;
        video.badge = badge;
        video.itemType = MediaItem.TYPE_VIDEO;
        return video;
    }

    private List<Video> fill(Video... videos) {
        return mDurations.fill(Arrays.asList(videos), mFilledLater::put);
    }

    @Test
    public void aCarouselCardTakesTheTimeTheSameVideoHasInAnotherRow() {
        // The logged case: OLcFATfMD8E, no time in the carousel, 23:05 under "Recommended".
        Video carousel = card("OLcFATfMD8E", null);
        Video recommended = card("OLcFATfMD8E", "23:05");

        List<Video> changed = fill(carousel, card("-T5ph3aZXmM", "10:51"), recommended);

        assertEquals("23:05", carousel.badge);
        assertEquals(Arrays.asList(carousel), changed);
        assertTrue(mAsked.isEmpty());
    }

    @Test
    public void aTimeFromALaterPageFillsAnEarlierCard() {
        Video carousel = card("yMQ2tE3tllc", null);
        fill(carousel); // first page: nothing to copy, so it is looked up
        assertEquals(Arrays.asList("yMQ2tE3tllc"), mAsked);

        Video later = card("yMQ2tE3tllc", "11:00");
        List<Video> changed = fill(carousel, later); // the next page brings the same video with its time

        assertEquals("11:00", carousel.badge);
        assertEquals(Arrays.asList(carousel), changed);
    }

    @Test
    public void aVideoWithNoTimeAnywhereIsLookedUpOnceAndFilledWhenFound() {
        Video only = card("C_Hkn43Ehy4", null);

        fill(only);
        fill(only);
        assertEquals(Arrays.asList("C_Hkn43Ehy4"), mAsked);

        mPending.get("C_Hkn43Ehy4").onFound("26:20");
        assertEquals("26:20", mFilledLater.get("C_Hkn43Ehy4"));

        List<Video> changed = MissingDurations.apply(Arrays.asList(only), "C_Hkn43Ehy4", "26:20");
        assertEquals("26:20", only.badge);
        assertEquals(Arrays.asList(only), changed);
    }

    @Test
    public void aLookupWithoutATimeChangesNothing() {
        fill(card("dvdfU70Muso", null));
        mPending.get("dvdfU70Muso").onFound(null);
        mPending.get("dvdfU70Muso").onFound("LIVE");
        assertTrue(mFilledLater.isEmpty());
    }

    @Test
    public void onlyAFewLookupsStartAtOnce() {
        List<Video> videos = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            videos.add(card("v" + i, null));
        }
        mDurations.fill(videos, mFilledLater::put);
        assertEquals(MissingDurations.MAX_LOOKUPS_PER_PASS, mAsked.size());

        mDurations.fill(videos, mFilledLater::put); // the next update asks for the next few
        assertEquals(2 * MissingDurations.MAX_LOOKUPS_PER_PASS, mAsked.size());
    }

    @Test
    public void cardsThatHaveNoTimeOnPurposeAreLeftAlone() {
        Video live = card("live", null);
        live.isLive = true;
        Video upcoming = card("upcoming", null);
        upcoming.isUpcoming = true;
        Video shorts = card("short", null);
        shorts.isShorts = true;
        Video playlist = card(null, null);
        playlist.playlistId = "PL1";
        playlist.itemType = MediaItem.TYPE_PLAYLIST;

        List<Video> changed = fill(live, upcoming, shorts, playlist, card("live", "1:00"), card("short", "0:30"));

        assertTrue(changed.isEmpty());
        assertNull(live.badge);
        assertNull(shorts.badge);
        assertTrue(mAsked.isEmpty());
    }

    @Test
    public void onlyTimesCount() {
        assertTrue(MissingDurations.isTime("4:05"));
        assertTrue(MissingDurations.isTime("1:02:03"));
        assertTrue(!MissingDurations.isTime("LIVE"));
        assertTrue(!MissingDurations.isTime("50 videos"));
        assertTrue(!MissingDurations.isTime(null));
    }

    @Test
    public void theLengthIsReadFromTheReplayItemOfAWatchNextResponse() {
        String json = "{\"contents\":{\"singleColumnWatchNextResults\":{\"autoplay\":{\"autoplay\":"
                + "{\"replayVideoRenderer\":{\"pivotVideoRenderer\":{\"videoId\":\"C_Hkn43Ehy4\",\"lengthText\":"
                + "{\"accessibility\":{\"accessibilityData\":{\"label\":\"26 minutes, 20 seconds\"}},"
                + "\"simpleText\":\"26:20\"}}}}}}}}";
        assertEquals("26:20", DurationLookup.lengthText(json));
        assertNull(DurationLookup.lengthText("{\"contents\":{}}"));
        assertNull(DurationLookup.lengthText("not json"));
    }
}
