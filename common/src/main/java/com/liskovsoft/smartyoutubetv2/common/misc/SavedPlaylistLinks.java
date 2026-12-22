package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * NEWTUBE(playlist-menu): YouTube playlists saved while signed out ("Save playlist"), kept on the
 * phone the way {@link LocalWatchLater} keeps videos. Only the link and what its card shows is
 * stored, never the videos: opening it asks YouTube, so it always lists what the playlist holds now.
 * They show in the signed-out Playlists section after the phone's own playlists, and are offered to
 * the account after signing in ({@link LocalPlaylistsCopy}).
 */
public final class SavedPlaylistLinks {
    private static final String PREFS_NAME = "newtube_saved_playlists";
    private static final String KEY_LINKS = "links";
    /** The last saved list that couldn't be read in full, as it was. */
    private static final String KEY_DAMAGED = "links_damaged";
    /** How many times a playlist was saved, ever ({@link #saves}). */
    private static final String KEY_SAVES = "saves";

    private static volatile SavedPlaylistLinks sInstance;

    private final SharedPreferences mPrefs;
    /** Newest first; loaded once. */
    private List<Video> mLinks;

    public static SavedPlaylistLinks instance(@NonNull Context context) {
        if (sInstance == null) {
            synchronized (SavedPlaylistLinks.class) {
                if (sInstance == null) {
                    sInstance = new SavedPlaylistLinks(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    @VisibleForTesting
    static void resetForTests() {
        sInstance = null;
    }

    private SavedPlaylistLinks(Context context) {
        mPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized boolean contains(@Nullable String playlistId) {
        return indexOf(playlistId) >= 0;
    }

    /** Saves the playlist {@code card} stands for, first in the list; once. Phone playlists are not links. */
    public synchronized void add(@Nullable Video card) {
        String id = card != null ? card.getCardPlaylistId() : null;
        if (id == null || LocalPlaylists.isLocalId(id)) {
            return;
        }
        int index = indexOf(id);
        if (index >= 0) {
            links().remove(index);
        }
        links().add(0, linkCard(id, card.getTitle(), card.getSecondTitle(), card.badge, card.getCardImageUrl()));
        persist();
        mPrefs.edit().putLong(KEY_SAVES, saves() + 1).apply();
    }

    public synchronized void remove(@Nullable String playlistId) {
        int index = indexOf(playlistId);
        if (index >= 0) {
            links().remove(index);
            persist();
        }
    }

    /** Cards for the Playlists section, newest first: copies, so a screen that changes one changes nothing here. */
    @NonNull
    public synchronized List<Video> cards() {
        List<Video> result = new ArrayList<>();
        for (Video link : links()) {
            result.add(linkCard(link.playlistId, link.title, link.secondTitle, link.badge, link.cardImageUrl));
        }
        return result;
    }

    /** It only grows, so "saved anything since?" is a comparison ({@link LocalPlaylistsCopy#whatToOffer}). */
    public long saves() {
        return mPrefs.getLong(KEY_SAVES, 0);
    }

    /** A card that is nothing but the playlist: no video, no page key, nothing of where it was found. */
    @NonNull
    private static Video linkCard(String id, @Nullable String title, @Nullable CharSequence secondTitle,
                                  @Nullable String badge, @Nullable String cardImageUrl) {
        Video card = new Video();
        card.playlistId = id;
        card.title = title != null ? title : id;
        card.secondTitle = secondTitle;
        card.badge = badge;
        card.cardImageUrl = cardImageUrl;
        card.itemType = MediaItem.TYPE_PLAYLIST;
        return card;
    }

    private int indexOf(@Nullable String playlistId) {
        if (playlistId != null) {
            List<Video> links = links();
            for (int i = 0; i < links.size(); i++) {
                if (playlistId.equals(links.get(i).playlistId)) {
                    return i;
                }
            }
        }
        return -1;
    }

    @NonNull
    private List<Video> links() {
        if (mLinks == null) {
            mLinks = new ArrayList<>();
            String json = mPrefs.getString(KEY_LINKS, null);
            if (json != null && !parse(json, mLinks)) {
                // Put aside before the next save writes over it: a damaged file can still be recovered.
                mPrefs.edit().putString(KEY_DAMAGED, json).apply();
            }
        }
        return mLinks;
    }

    /** Reads the saved links one by one; false when any of it couldn't be read. */
    private static boolean parse(@NonNull String json, @NonNull List<Video> links) {
        JSONArray array;
        try {
            array = new JSONArray(json);
        } catch (JSONException e) {
            return false;
        }
        boolean intact = true;
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            String id = object != null ? object.optString("id", "") : "";
            if (id.isEmpty()) {
                intact = false;
                continue;
            }
            links.add(linkCard(id, object.optString("title", id), text(object, "secondTitle"),
                    text(object, "badge"), text(object, "image")));
        }
        return intact;
    }

    @Nullable
    private static String text(@NonNull JSONObject object, @NonNull String key) {
        String value = object.optString(key, "");
        return value.isEmpty() ? null : value;
    }

    private void persist() {
        try {
            JSONArray array = new JSONArray();
            for (Video link : links()) {
                JSONObject object = new JSONObject(); // a null value leaves its key out
                object.put("id", link.playlistId);
                object.put("title", link.title);
                object.put("secondTitle", link.secondTitle != null ? link.secondTitle.toString() : null);
                object.put("badge", link.badge);
                object.put("image", link.cardImageUrl);
                array.put(object);
            }
            mPrefs.edit().putString(KEY_LINKS, array.toString()).apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e); // only for NaN numbers, which none of these are
        }
    }
}
