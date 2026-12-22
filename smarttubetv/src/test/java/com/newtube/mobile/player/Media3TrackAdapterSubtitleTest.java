package com.newtube.mobile.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;

import com.google.common.collect.ImmutableList;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.ExoFormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.ArrayList;
import java.util.List;

/**
 * NEWTUBE(captions-language): which caption track a remembered pick turns on when the next video
 * starts. The generated MPD numbers its adaptation sets in order (YouTubeMPDBuilder: id = mId++)
 * and puts the track's display name in {@code lang}: "English", "English (auto-generated)*" (the
 * trailing "*" marks auto-generated and auto-translated tracks), "Spanish*" (a translation, listed
 * after the video's own tracks). So the same id is a different language on every video.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class Media3TrackAdapterSubtitleTest {
    private DefaultTrackSelector selector;
    private Media3TrackAdapter adapter;

    @Before
    public void setUp() {
        selector = new DefaultTrackSelector(RuntimeEnvironment.getApplication());
        adapter = new Media3TrackAdapter(selector);
    }

    /** A DASH caption track: positional id, the display name as its language, no label. */
    private static Format dash(String id, String name) {
        return new Format.Builder().setId(id).setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(name).build();
    }

    /** A SABR sidecar caption track: vssId, language code and display name. */
    private static Format sabr(String vssId, String code, String name) {
        return new Format.Builder().setId(vssId).setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(code).setLabel(name).build();
    }

    private static Tracks video(Format... captions) {
        List<Tracks.Group> groups = new ArrayList<>();
        for (Format caption : captions) {
            TrackGroup group = new TrackGroup(caption.id + "-" + caption.language, caption);
            groups.add(new Tracks.Group(group, false, new int[]{C.FORMAT_HANDLED}, new boolean[1]));
        }
        return new Tracks(ImmutableList.copyOf(groups));
    }

    /** Pick {@code name} on one video the way the captions sheet does: the offered item. */
    private FormatItem pickOn(Tracks tracks, String name) {
        adapter.onSourceChanged();
        adapter.onTracksChanged(tracks);
        for (FormatItem item : adapter.getFormats(TrackSelectorManager.RENDERER_INDEX_SUBTITLE)) {
            if (name.equalsIgnoreCase(item.getLanguage())) {
                adapter.selectFormat(item);
                return item;
            }
        }
        throw new AssertionError("not offered: " + name);
    }

    /** The next video starts with the same stored pick. */
    private void nextVideo(Tracks tracks) {
        adapter.onSourceChanged();
        adapter.onTracksChanged(tracks);
    }

    /** The caption track turned on, or null when captions are off. */
    private Format captionsOn() {
        DefaultTrackSelector.Parameters parameters = selector.getParameters();
        if (parameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            return null;
        }
        for (TrackSelectionOverride override : parameters.overrides.values()) {
            if (override.getType() == C.TRACK_TYPE_TEXT) {
                return override.mediaTrackGroup.getFormat(override.trackIndices.get(0));
            }
        }
        throw new AssertionError("captions enabled with no track pinned: media3 would choose one");
    }

    private static void assertOn(String name, Format format) {
        assertNotNull("captions on", format);
        String shown = format.label != null ? format.label : format.language;
        assertTrue("expected " + name + " but got " + shown, name.equalsIgnoreCase(shown));
    }

    @Test
    public void staleIdFromThePreviousVideoDoesNotPickAnotherLanguage() {
        pickOn(video(dash("4", "Spanish"), dash("5", "English")), "English");

        nextVideo(video(dash("4", "French"), dash("5", "Russian"), dash("6", "English")));

        assertOn("English", captionsOn());
    }

    @Test
    public void humanTrackIsPreferredOverAutoGenerated() {
        pickOn(video(dash("4", "English")), "English");

        nextVideo(video(dash("4", "English (auto-generated)*"), dash("5", "English")));

        assertOn("English", captionsOn());
    }

    @Test
    public void autoGeneratedPickAlsoPrefersAHumanTrack() {
        pickOn(video(dash("4", "English (auto-generated)*")), "English (auto-generated)*");

        nextVideo(video(dash("4", "English (auto-generated)*"), dash("5", "English")));

        assertOn("English", captionsOn());
    }

    @Test
    public void autoGeneratedIsTheFallbackForAHumanPick() {
        pickOn(video(dash("4", "English")), "English");

        nextVideo(video(dash("4", "Spanish"), dash("5", "English (auto-generated)*"), dash("6", "English*")));

        assertOn("English (auto-generated)*", captionsOn());
    }

    @Test
    public void regionalVariantCountsAsTheSameLanguage() {
        pickOn(video(dash("4", "English")), "English");

        nextVideo(video(dash("4", "French"), dash("5", "English (United Kingdom)")));

        assertOn("English (United Kingdom)", captionsOn());
    }

    @Test
    public void noTrackInTheLanguageTurnsCaptionsOff() {
        pickOn(video(dash("4", "English")), "English");

        nextVideo(video(dash("4", "Hebrew"), dash("5", "Arabic")));

        assertNull(captionsOn());
    }

    @Test
    public void aTranslationIsNotTurnedOnForAnOwnTrackPick() {
        pickOn(video(dash("4", "English")), "English");

        // A Spanish video whose only English is YouTube's machine translation.
        nextVideo(video(dash("4", "Spanish"), dash("5", "Afrikaans*"), dash("6", "English*")));

        assertNull(captionsOn());
    }

    @Test
    public void aTranslationPickKeepsItsTranslation() {
        pickOn(video(dash("4", "English"), dash("5", "Spanish*")), "Spanish*");

        nextVideo(video(dash("4", "Japanese"), dash("5", "Japanese (auto-generated)*"),
                dash("6", "English*"), dash("7", "Spanish*")));

        assertOn("Spanish*", captionsOn());
    }

    @Test
    public void captionsComeBackOnTheNextVideoThatHasTheLanguage() {
        pickOn(video(dash("4", "English")), "English");
        nextVideo(video(dash("4", "Hebrew")));
        assertNull(captionsOn());

        nextVideo(video(dash("4", "German"), dash("5", "English")));

        assertOn("English", captionsOn());
    }

    @Test
    public void languageCodePickDoesNotMatchInsideAnotherName() {
        // A pick stored as a bare code (casting / remote control).
        adapter.selectFormat(ExoFormatItem.fromSubtitleParams("en"));

        nextVideo(video(sabr(".fr", "fr", "French"), sabr(".en", "en", "English")));

        assertOn("English", captionsOn());
    }

    @Test
    public void sabrTracksMatchByNameAcrossVideos() {
        pickOn(video(sabr(".en", "en", "English"), sabr(".de", "de", "German")), "German");

        nextVideo(video(sabr(".en", "en", "English"), sabr("a.de", "de", "German (auto-generated)*"),
                sabr(".de", "de", "German")));

        assertOn("German", captionsOn());
    }

    @Test
    public void captionsOffStaysOffEvenWithADefaultFlaggedTrack() {
        adapter.selectFormat(FormatItem.SUBTITLE_NONE);

        Format flagged = new Format.Builder().setId("4").setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("English").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build();
        nextVideo(video(flagged));

        assertNull(captionsOn());
        assertFalse(selector.getParameters().overrides.values().stream()
                .anyMatch(o -> o.getType() == C.TRACK_TYPE_TEXT));
    }

    @Test
    public void storedIdIsOnlyATiebreakWithinTheSameName() {
        pickOn(video(dash("4", "English"), dash("5", "English")), "English");

        nextVideo(video(dash("4", "English"), dash("5", "English")));

        assertEquals("4", captionsOn().id);
    }
}
