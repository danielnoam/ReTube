package com.newtube.mobile.ui.browse;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
 * Trello "Video time doesnt always show": Home's "Previews for you" carousel tiles come with a title
 * and a thumbnail only (Galaxy S23 log and screenshot, 2026-12-17). Cards take time and info line from
 * the same video elsewhere, or look them up.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MissingDetailsTest {
    private final List<String> mAsked = new ArrayList<>();
    private final Map<String, MissingDetails.Found> mPending = new HashMap<>();
    private final Map<String, MissingDetails.Details> mFilledLater = new HashMap<>();
    private final MissingDetails mDetails = new MissingDetails((videoId, found) -> {
        mAsked.add(videoId);
        mPending.put(videoId, found);
    });

    /** A card as the carousel delivers it: title only. */
    private static Video carousel(String videoId) {
        Video video = new Video();
        video.videoId = videoId;
        video.itemType = MediaItem.TYPE_VIDEO;
        return video;
    }

    /** A card from a regular row: time, info line, channel. */
    private static Video full(String videoId, String time, String info, String author, String channelId) {
        Video video = carousel(videoId);
        video.badge = time;
        video.secondTitle = info;
        video.author = author;
        video.channelId = channelId;
        return video;
    }

    private List<Video> fill(Video... videos) {
        return mDetails.fill(Arrays.asList(videos), mFilledLater::put);
    }

    @Test
    public void aCarouselCardTakesTimeAndInfoLineFromTheSameVideoInAnotherRow() {
        // The logged case: OLcFATfMD8E, nothing in the carousel, 23:05 and its line under "Recommended".
        Video card = carousel("OLcFATfMD8E");
        Video recommended = full("OLcFATfMD8E", "23:05", "DumbsLIVE · 120K · 2d ago", "DumbsLIVE", "UCdumbs");

        List<Video> changed = fill(card, full("-T5ph3aZXmM", "10:51", "A · 1K · 1h ago", "A", "UCa"), recommended);

        assertEquals("23:05", card.badge);
        assertEquals("DumbsLIVE · 120K · 2d ago", card.secondTitle.toString());
        assertEquals("DumbsLIVE", card.author);
        assertEquals("UCdumbs", card.channelId);
        assertEquals(Arrays.asList(card), changed);
        assertTrue(mAsked.isEmpty());
    }

    @Test
    public void whatACardHasIsNeverReplaced() {
        Video card = carousel("dvdfU70Muso");
        card.secondTitle = "Its own line";
        card.author = "Own";

        fill(card, full("dvdfU70Muso", "23:46", "Other line", "Other", "UCother"));

        assertEquals("23:46", card.badge);
        assertEquals("Its own line", card.secondTitle.toString());
        assertEquals("Own", card.author);
        assertEquals("UCother", card.channelId); // it had none
    }

    @Test
    public void aLaterPageFillsAnEarlierCard() {
        Video card = carousel("yMQ2tE3tllc");
        fill(card); // first page: nothing to copy, so it is looked up
        assertEquals(Arrays.asList("yMQ2tE3tllc"), mAsked);

        List<Video> changed = fill(card, full("yMQ2tE3tllc", "11:00", "LTT · 300K · 5h ago", "LTT", "UCltt"));

        assertEquals("11:00", card.badge);
        assertEquals("LTT · 300K · 5h ago", card.secondTitle.toString());
        assertEquals(Arrays.asList(card), changed);
    }

    @Test
    public void aVideoOnlyInTheCarouselIsLookedUpOnceAndGetsEverythingFound() {
        Video card = carousel("C_Hkn43Ehy4");

        fill(card);
        fill(card);
        assertEquals(Arrays.asList("C_Hkn43Ehy4"), mAsked);

        mPending.get("C_Hkn43Ehy4").onFound(
                new MissingDetails.Details("26:20", "SomeOrdinaryGamers", "UCtMVHI3AJD4Qk4hcbZnI9ZQ", "642K", "1d ago"));
        MissingDetails.Details found = mFilledLater.get("C_Hkn43Ehy4");
        assertNotNull(found);

        List<Video> changed = MissingDetails.apply(Arrays.asList(card), "C_Hkn43Ehy4", found);
        assertEquals(Arrays.asList(card), changed);
        assertEquals("26:20", card.badge);
        assertEquals("SomeOrdinaryGamers", card.author);
        assertEquals("UCtMVHI3AJD4Qk4hcbZnI9ZQ", card.channelId);
        String info = card.secondTitle.toString();
        assertTrue(info, info.contains("SomeOrdinaryGamers") && info.contains("642K") && info.contains("1d ago"));
    }

    @Test
    public void detailsWithMissingFieldsFillOnlyWhatTheyHave() {
        Video card = carousel("p_sdoTnpX6c");
        fill(card);
        mPending.get("p_sdoTnpX6c").onFound(new MissingDetails.Details("15:20", null, null, null, null));

        MissingDetails.apply(Arrays.asList(card), "p_sdoTnpX6c", mFilledLater.get("p_sdoTnpX6c"));
        assertEquals("15:20", card.badge);
        assertNull(card.secondTitle);
        assertNull(card.author);
    }

    @Test
    public void aLookupWithNothingUsefulChangesNothing() {
        fill(carousel("LP35JfZhW8g"));
        mPending.get("LP35JfZhW8g").onFound(null);
        mPending.get("LP35JfZhW8g").onFound(new MissingDetails.Details("LIVE", " ", null, "", null));
        assertTrue(mFilledLater.isEmpty());
    }

    @Test
    public void aMissingInfoLineAloneStartsNoLookup() {
        // Some playlist rows have a time and no info line: fill from elsewhere if possible, never fetch.
        Video row = carousel("PL_row");
        row.badge = "4:05";
        fill(row);
        assertTrue(mAsked.isEmpty());
    }

    @Test
    public void onlyAFewLookupsStartAtOnce() {
        List<Video> videos = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            videos.add(carousel("v" + i));
        }
        mDetails.fill(videos, mFilledLater::put);
        assertEquals(MissingDetails.MAX_LOOKUPS_PER_PASS, mAsked.size());

        mDetails.fill(videos, mFilledLater::put); // the next update asks for the next few
        assertEquals(2 * MissingDetails.MAX_LOOKUPS_PER_PASS, mAsked.size());
    }

    @Test
    public void cardsThatHaveNoTimeOnPurposeAreLeftAlone() {
        Video live = carousel("live");
        live.isLive = true;
        Video upcoming = carousel("upcoming");
        upcoming.isUpcoming = true;
        Video shorts = carousel("short");
        shorts.isShorts = true;
        Video playlist = carousel(null);
        playlist.playlistId = "PL1";
        playlist.itemType = MediaItem.TYPE_PLAYLIST;

        List<Video> changed = fill(live, upcoming, shorts, playlist,
                full("live", "1:00", "x", "x", "UCx"), full("short", "0:30", "y", "y", "UCy"));

        assertTrue(changed.isEmpty());
        assertNull(live.badge);
        assertNull(shorts.badge);
        assertTrue(mAsked.isEmpty());
    }

    @Test
    public void onlyTimesCount() {
        assertTrue(MissingDetails.isTime("4:05"));
        assertTrue(MissingDetails.isTime("1:02:03"));
        assertFalse(MissingDetails.isTime("LIVE"));
        assertFalse(MissingDetails.isTime("50 videos"));
        assertFalse(MissingDetails.isTime(null));
    }

    @Test
    public void theDetailsAreReadFromAWatchNextResponse() {
        // The shapes of a TV /next response (C_Hkn43Ehy4, fetched 2026-12-17), trimmed.
        String json = "{\"contents\":{\"singleColumnWatchNextResults\":{"
                + "\"results\":{\"results\":{\"contents\":[{\"itemSectionRenderer\":{\"contents\":["
                + "{\"videoMetadataRenderer\":{\"dateText\":{\"simpleText\":\"1d ago\"},"
                + "\"publishedTimeText\":{\"simpleText\":\"Published on Dec 15, 2026\"}}}]}}]}},"
                + "\"autoplay\":{\"autoplay\":{\"replayVideoRenderer\":{\"pivotVideoRenderer\":{"
                + "\"videoId\":\"C_Hkn43Ehy4\","
                + "\"shortBylineText\":{\"runs\":[{\"text\":\"SomeOrdinaryGamers\",\"navigationEndpoint\":"
                + "{\"browseEndpoint\":{\"browseId\":\"UCtMVHI3AJD4Qk4hcbZnI9ZQ\"}}}]},"
                + "\"viewCountText\":{\"simpleText\":\"642K\"},"
                + "\"lengthText\":{\"simpleText\":\"26:20\"}}}}}}}}";

        MissingDetails.Details details = DetailsLookup.parse(json);

        assertNotNull(details);
        assertEquals("26:20", details.time);
        assertEquals("SomeOrdinaryGamers", details.author);
        assertEquals("UCtMVHI3AJD4Qk4hcbZnI9ZQ", details.channelId);
        assertEquals("642K", details.views);
        assertEquals("1d ago", details.age);
        assertNull(DetailsLookup.parse("{\"contents\":{}}"));
        assertNull(DetailsLookup.parse("not json"));
    }
}
