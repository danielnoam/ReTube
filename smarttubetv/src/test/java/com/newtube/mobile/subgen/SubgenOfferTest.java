package com.newtube.mobile.subgen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class SubgenOfferTest {
    @Test
    public void spokenLanguageComesFromTheAudioTagFirst() {
        assertEquals("en", SubgenOffer.spokenLanguage("en-US", "שלום"));
        assertEquals("he", SubgenOffer.spokenLanguage("iw", null));
        assertEquals("he", SubgenOffer.spokenLanguage(null, "פרק 3: מבוא"));
        assertNull(SubgenOffer.spokenLanguage(null, "Episode 3"));
    }

    @Test
    public void offeredWhenTheVideoHasNoCaptions() {
        assertTrue(SubgenOffer.shouldOffer(true, null, Collections.emptyList(), false));
    }

    @Test
    public void offeredWhenNoCaptionIsInTheSpokenLanguage() {
        assertTrue(SubgenOffer.shouldOffer(true, "he", Arrays.asList("en", "ru"), false));
        assertFalse(SubgenOffer.shouldOffer(true, "he", Arrays.asList("en", "iw"), false));
        assertFalse(SubgenOffer.shouldOffer(true, "en", Arrays.asList("en-GB"), false));
    }

    @Test
    public void notOfferedForUnknownOrUnsupportedLanguagesWithCaptions() {
        assertFalse(SubgenOffer.shouldOffer(true, null, Collections.singletonList("en"), false));
        assertFalse(SubgenOffer.shouldOffer(true, "fr", Collections.singletonList("en"), false));
    }

    @Test
    public void neverForLiveOrUnsupportedPhones() {
        assertFalse(SubgenOffer.shouldOffer(true, null, Collections.emptyList(), true));
        assertFalse(SubgenOffer.shouldOffer(false, null, Collections.emptyList(), false));
    }

    @Test
    public void defaultLanguagePrefersSpokenThenDevice() {
        assertEquals("he", SubgenOffer.defaultLanguage("he", "en"));
        assertEquals("he", SubgenOffer.defaultLanguage("fr", "iw"));
        assertEquals("en", SubgenOffer.defaultLanguage(null, "fr"));
    }

    @Test
    public void estimateGrowsWithLengthAndDownload() {
        long short_ = SubgenOffer.estimateSeconds(60, SttCatalog.ENGLISH, 0);
        long longer = SubgenOffer.estimateSeconds(3600, SttCatalog.ENGLISH, 0);
        long download = SubgenOffer.estimateSeconds(3600, SttCatalog.ENGLISH, 200L * 1024 * 1024);
        assertTrue(longer > short_);
        assertTrue(download > longer);
    }
}
