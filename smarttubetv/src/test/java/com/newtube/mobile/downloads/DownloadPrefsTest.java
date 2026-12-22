package com.newtube.mobile.downloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;


import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/** The single default quality, carried over from the old ordered list, and the new defaults. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class DownloadPrefsTest {
    private Context mContext;
    private SharedPreferences mPrefs;

    @Before
    public void setUp() {
        mContext = RuntimeEnvironment.getApplication();
        mPrefs = mContext.getSharedPreferences("retube_download_prefs", Context.MODE_PRIVATE);
        mPrefs.edit().clear().commit();
    }

    @Test
    public void nothingSetMeans1080pAndTheSheet() {
        assertEquals(1080, DownloadPrefs.getDefaultQuality(mContext));
        assertFalse(DownloadPrefs.isInstantDownload(mContext));
    }

    @Test
    public void theOldListsFirstSwitchedOnQualityCarriesOverWithInstantOn() {
        mPrefs.edit().putString("quality_order", "1080,720,480").putString("quality_on", "480,720").commit();

        assertEquals(720, DownloadPrefs.getDefaultQuality(mContext));
        assertTrue(DownloadPrefs.isInstantDownload(mContext));
    }

    @Test
    public void theOldListWithNothingOnKeepsAsking() {
        mPrefs.edit().putString("quality_order", "720,1080").putString("quality_on", "").commit();

        assertEquals(1080, DownloadPrefs.getDefaultQuality(mContext));
        assertFalse(DownloadPrefs.isInstantDownload(mContext));
    }

    @Test
    public void aChoiceOverridesTheOldList() {
        mPrefs.edit().putString("quality_on", "720").commit();
        DownloadPrefs.setDefaultQuality(mContext, DownloadOptions.QUALITY_AUDIO);
        DownloadPrefs.setInstantDownload(mContext, false);

        assertEquals(DownloadOptions.QUALITY_AUDIO, DownloadPrefs.getDefaultQuality(mContext));
        assertFalse(DownloadPrefs.isInstantDownload(mContext));
    }

    @Test
    public void anUnknownStoredQualityFallsBack() {
        mPrefs.edit().putInt("default_quality", 999).commit();

        assertEquals(1080, DownloadPrefs.getDefaultQuality(mContext));
    }

    @Test
    public void initDefaultsStoresOnceAndKeepsAnExplicitChoice() {
        DownloadPrefs.setSubtitlesEnabled(mContext, false);
        DownloadPrefs.initDefaults(mContext);
        assertFalse(DownloadPrefs.isSubtitlesEnabled(mContext));

        mPrefs.edit().clear().commit();
        DownloadPrefs.initDefaults(mContext);
        assertTrue(mPrefs.contains("subtitles"));
        boolean first = DownloadPrefs.isSubtitlesEnabled(mContext);
        DownloadPrefs.initDefaults(mContext);
        assertEquals(first, DownloadPrefs.isSubtitlesEnabled(mContext));
    }

    @Test
    public void generatingIsOffAndAutomaticByDefault() {
        assertFalse(DownloadPrefs.isSubtitleGenerateEnabled(mContext));
        assertEquals(DownloadPrefs.GENERATE_AUTO, DownloadPrefs.getSubtitleGenerateLanguage(mContext));
    }

    @Test
    public void generateRequestAndOutputFolderSurviveARestart() throws Exception {
        DownloadItem item = DownloadItem.pending("abc", "Title", null, null, 720, 1000);
        item.generateLanguage = "he";
        item.relativePath = "Movies/ReTube";

        DownloadItem back = DownloadItem.fromJson(item.toJson());

        assertEquals("he", back.generateLanguage);
        assertEquals("Movies/ReTube", back.relativePath);
        assertEquals(null, back.dirDocument);
    }

    @Test
    public void sidecarBaseNameDropsTheExtension() {
        assertEquals("Clip (1)", DownloadSubgen.baseName("Clip (1).mp4"));
        assertEquals("NoExt", DownloadSubgen.baseName("NoExt"));
        assertEquals("video", DownloadSubgen.baseName(null));
    }
}
