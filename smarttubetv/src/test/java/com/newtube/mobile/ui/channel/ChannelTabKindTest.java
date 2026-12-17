package com.newtube.mobile.ui.channel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/** NEWTUBE(channel-header): the sort chips go on the tabs whose params name Videos or Live. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ChannelTabKindTest {
    @Test
    public void tvShelvesOfMarquesBrownlee() {
        // The shelf endpoints of the TV channel page, 2026-12-17.
        assertEquals("videos", ChannelTabKind.of("EgZ2aWRlb3MYAyAAcALyBg0KCzoEIgIIBKIBAggB"));
        assertEquals("streams", ChannelTabKind.of("EgdzdHJlYW1z8gYECgJ6AA%3D%3D"));
        assertEquals("shorts", ChannelTabKind.of("EgZzaG9ydHPyBgUKA5oBAA%3D%3D"));
    }

    @Test
    public void onlyVideosAndLiveAreSorted() {
        assertTrue(ChannelTabKind.isSortable(ChannelTabKind.of("EgZ2aWRlb3PyBgQKAjoA")));
        assertTrue(ChannelTabKind.isSortable(ChannelTabKind.of("EgdzdHJlYW1z8gYECgJ6AA==")));
        assertFalse(ChannelTabKind.isSortable(ChannelTabKind.of("EglwbGF5bGlzdHPyBgQKAkIA")));
        assertFalse(ChannelTabKind.isSortable(null));
    }

    @Test
    public void paramsThatNameNoTab() {
        assertNull(ChannelTabKind.of(null));
        assertNull(ChannelTabKind.of(""));
        assertNull(ChannelTabKind.of("8gYHEgVqAIABAg%3D%3D")); // a shortcut row's params
        assertNull(ChannelTabKind.of("not base64 at all!"));
    }
}
