package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.reactivex.rxjava3.core.Observable;

/** NEWTUBE(playlist-menu): playlists saved while signed out, and their copy to an account. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class SavedPlaylistLinksTest {
    private static final String ACCOUNT = "someone@example.com";
    private Context mContext;
    private final List<String> mSaved = new ArrayList<>();
    private String mRefused;

    @Before
    public void setUp() {
        mContext = RuntimeEnvironment.getApplication();
        for (String prefs : new String[] {"newtube_saved_playlists", "newtube_playlists",
                "newtube_playlist_copies", "newtube_watch_later"}) {
            mContext.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().clear().commit();
        }
        SavedPlaylistLinks.resetForTests();
        LocalPlaylists.resetForTests();
        LocalWatchLater.resetForTests();
    }

    /** A search result: only the browse id, and where it was found. */
    private static Video searchCard(String playlistId, String title) {
        Video card = new Video();
        card.channelId = "VL" + playlistId;
        card.title = title;
        card.secondTitle = "Someone";
        card.badge = "12 videos";
        card.cardImageUrl = "https://i.ytimg.com/" + playlistId + ".jpg";
        return card;
    }

    private static List<String> ids(List<Video> cards) {
        List<String> ids = new ArrayList<>();
        for (Video card : cards) {
            ids.add(card.playlistId);
        }
        return ids;
    }

    private MediaItemService account() {
        return (MediaItemService) Proxy.newProxyInstance(MediaItemService.class.getClassLoader(),
                new Class<?>[] {MediaItemService.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("savePlaylistObserve")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    if (args[0].equals(mRefused)) {
                        return Observable.error(new IllegalStateException("refused"));
                    }
                    mSaved.add((String) args[0]);
                    return Observable.empty();
                });
    }

    @Test
    public void savedLinksSurviveARestartAsPlaylistCards() {
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLa", "A"));
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLb", "B"));
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLa", "A")); // again: moves up, not twice
        SavedPlaylistLinks.resetForTests();

        List<Video> cards = SavedPlaylistLinks.instance(mContext).cards();
        assertEquals(Arrays.asList("PLa", "PLb"), ids(cards));
        Video card = cards.get(0);
        assertEquals("A", card.title);
        assertEquals("Someone", card.secondTitle.toString());
        assertEquals("12 videos", card.badge);
        assertEquals("https://i.ytimg.com/PLa.jpg", card.cardImageUrl);
        assertTrue(card.isPlaylistCard());
        assertNull(card.channelId); // opens as the playlist, not through the search card's browse id
    }

    @Test
    public void removingForgetsTheLink() {
        SavedPlaylistLinks links = SavedPlaylistLinks.instance(mContext);
        links.add(searchCard("PLa", "A"));
        assertTrue(links.contains("PLa"));
        links.remove("PLa");
        assertFalse(links.contains("PLa"));
        assertTrue(links.cards().isEmpty());
    }

    @Test
    public void whatIsNoPlaylistOfYouTubesIsNotSaved() {
        SavedPlaylistLinks links = SavedPlaylistLinks.instance(mContext);
        Video channel = new Video();
        channel.channelId = "UCabc";
        links.add(channel);
        Video local = new Video();
        local.playlistId = LocalPlaylists.ID_PREFIX + "1";
        links.add(local);
        links.add(null);
        assertTrue(links.cards().isEmpty());
        assertEquals(0, links.saves());
    }

    @Test
    public void aDamagedEntryCostsOnlyItself() {
        mContext.getSharedPreferences("newtube_saved_playlists", Context.MODE_PRIVATE).edit()
                .putString("links", "[{\"title\":\"no id\"},{\"id\":\"PLa\",\"title\":\"A\"}]").commit();
        assertEquals(Collections.singletonList("PLa"), ids(SavedPlaylistLinks.instance(mContext).cards()));
        assertTrue(mContext.getSharedPreferences("newtube_saved_playlists", Context.MODE_PRIVATE)
                .contains("links_damaged"));
    }

    @Test
    public void afterSigningInTheyAreOfferedAndSavedToTheAccountOnce() {
        assertNull(LocalPlaylistsCopy.whatToOffer(mContext, ACCOUNT));
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLa", "A"));
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLb", "B"));
        assertArrayEquals(new int[] {2, 0}, LocalPlaylistsCopy.whatToOffer(mContext, ACCOUNT));

        LocalPlaylistsCopy.Outcome outcome = new LocalPlaylistsCopy.Outcome();
        LocalPlaylistsCopy.copy(mContext, account(), ACCOUNT, outcome).blockingAwait();

        assertEquals(Arrays.asList("PLa", "PLb"), mSaved); // oldest first keeps the account's order
        assertEquals(2, outcome.playlists());
        assertNull(LocalPlaylistsCopy.whatToOffer(mContext, ACCOUNT));
        assertArrayEquals(new int[] {2, 0}, LocalPlaylistsCopy.whatToOffer(mContext, "other@example.com"));
        assertEquals(2, SavedPlaylistLinks.instance(mContext).cards().size()); // still on the phone
    }

    @Test
    public void aRefusedLinkStaysToCopy() {
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLa", "A"));
        SavedPlaylistLinks.instance(mContext).add(searchCard("PLb", "B"));
        mRefused = "PLa";

        LocalPlaylistsCopy.Outcome outcome = new LocalPlaylistsCopy.Outcome();
        LocalPlaylistsCopy.copy(mContext, account(), ACCOUNT, outcome).blockingAwait();

        assertEquals(1, outcome.playlists());
        assertEquals(1, outcome.failedPlaylists());
        assertArrayEquals(new int[] {1, 0}, LocalPlaylistsCopy.whatToOffer(mContext, ACCOUNT));
    }
}
