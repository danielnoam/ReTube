package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.misc.VideoDownloads;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** What the download stack hears of a video's progress: it deletes files by it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class VideoStateControllerDownloadProgressTest {
    private final List<Float> reported = new ArrayList<>();
    private final Video video = new Video();
    private VideoStateController controller;
    private long positionMs;
    private long durationMs;

    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        GeneralData.instance(context).setHistoryState(GeneralData.HISTORY_DISABLED);
        video.videoId = "downloaded";
        VideoDownloads.setHandler((VideoDownloads.Handler) Proxy.newProxyInstance(
                VideoDownloads.Handler.class.getClassLoader(), new Class<?>[] {VideoDownloads.Handler.class},
                (proxy, method, args) -> {
                    assertEquals("onProgressSaved", method.getName());
                    reported.add(((Video) args[0]).percentWatched);
                    return null;
                }));
        PlaybackView player = (PlaybackView) Proxy.newProxyInstance(
                PlaybackView.class.getClassLoader(), new Class<?>[] {PlaybackView.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "containsMedia": return true;
                        case "getDurationMs": return durationMs;
                        case "getPositionMs":
                        case "getHistoryPositionMs": return positionMs;
                        case "getSpeed": return 1f;
                        case "isEmbed": return false;
                        default: throw new AssertionError("Unexpected player call: " + method.getName());
                    }
                });
        controller = new VideoStateController() {
            @Override public PlaybackView getPlayer() { return player; }
            @Override public Video getVideo() { return video; }
            @Override public Context getContext() { return context; }
            @Override protected long nowMs() { return 0; }
        };
    }

    @After
    public void tearDown() {
        VideoDownloads.setHandler(null);
    }

    @Test
    public void reportsThePercentageJustSaved() {
        durationMs = 100_000;
        positionMs = 96_000;
        controller.onSuggestionItemClicked(null);
        assertEquals(1, reported.size());
        assertEquals(96f, reported.get(0), 0.01f);
    }

    /** savePosition() marks a video whose length isn't known yet as fully viewed. */
    @Test
    public void anUnknownLengthIsNotReported() {
        durationMs = -1;
        controller.onSuggestionItemClicked(null);
        assertTrue(reported.isEmpty());
    }
}
