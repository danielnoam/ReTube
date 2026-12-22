package com.newtube.mobile.downloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.net.Uri;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.BaseMenuPresenter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.time.Duration;

/** Watched downloads: marked past the percentage, deleted only after the player leaves, with Undo. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class WatchedDownloadsTest {
    private Context mContext;
    private DownloadRegistry mRegistry;
    private String mOpen;
    private int mMessages;
    private Runnable mUndo;
    private WatchedDownloads mWatched;

    @Before
    public void setUp() {
        mContext = RuntimeEnvironment.getApplication();
        mContext.getSharedPreferences("retube_download_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        mRegistry = DownloadRegistry.instance(mContext);
        for (DownloadItem item : mRegistry.items()) {
            mRegistry.remove(item);
        }
        BaseMenuPresenter.setConfirmationSink((context, message, action, onAction) -> {
            mMessages++;
            mUndo = onAction;
        });
        mWatched = restarted();
        DownloadPrefs.setDeleteWatchedEnabled(mContext, true);
    }

    @After
    public void tearDown() {
        BaseMenuPresenter.setConfirmationSink(null);
        Playlist.instance().clear();
    }

    private WatchedDownloads restarted() {
        return new WatchedDownloads(mContext, id -> id.equals(mOpen), Runnable::run);
    }

    private DownloadItem download(String videoId, int quality) throws Exception {
        DownloadItem item = DownloadItem.pending(videoId, videoId, null, null, quality, 600_000);
        File file = File.createTempFile("download", ".mp4", mContext.getCacheDir());
        item.outputUri = Uri.fromFile(file).toString();
        item.state = DownloadItem.STATE_DONE;
        mRegistry.add(item);
        return item;
    }

    private static Video played(DownloadItem item, float percent) {
        Video video = new Video();
        video.videoId = item.videoId;
        video.localUri = item.outputUri;
        video.percentWatched = percent;
        return video;
    }

    private static boolean onDisk(DownloadItem item) {
        return new File(Uri.parse(item.outputUri).getPath()).exists();
    }

    private static void pass(long ms) {
        ShadowLooper.idleMainLooper();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static void passAll() {
        pass(WatchedDownloads.SETTLE_MS);
        pass(WatchedDownloads.GRACE_MS);
    }

    @Test
    public void offAnd95ByDefaultAndEveryChoiceIs90OrMore() {
        mContext.getSharedPreferences("retube_download_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        assertFalse(DownloadPrefs.isDeleteWatchedEnabled(mContext));
        assertEquals(95, DownloadPrefs.getDeleteWatchedPercent(mContext));
        for (int percent : DownloadPrefs.DELETE_WATCHED_PERCENTS) {
            assertTrue(percent >= 90);
        }
    }

    @Test
    public void offDeletesNothing() throws Exception {
        DownloadPrefs.setDeleteWatchedEnabled(mContext, false);
        DownloadItem item = download("a", 720);
        mWatched.onProgressSaved(played(item, 100));
        passAll();
        assertTrue(onDisk(item));
    }

    @Test
    public void deletedOncePastThePercentageAndLeft() throws Exception {
        DownloadItem item = download("a", 720);
        mWatched.onProgressSaved(played(item, 94.9f));
        passAll();
        assertTrue(onDisk(item));

        mOpen = "a";
        mWatched.onProgressSaved(played(item, 95));
        passAll();
        assertTrue("still open in the player", onDisk(item));
        assertEquals(0, mMessages);

        mOpen = null;
        mWatched.sweepSoon();
        pass(WatchedDownloads.SETTLE_MS);
        assertEquals(1, mMessages);
        assertTrue("Undo is still offered", onDisk(item));
        pass(WatchedDownloads.GRACE_MS);
        assertFalse(onDisk(item));
        assertNull(mRegistry.find(item.id));
    }

    @Test
    public void undoKeepsIt() throws Exception {
        DownloadItem item = download("a", 720);
        mWatched.onProgressSaved(played(item, 100));
        pass(WatchedDownloads.SETTLE_MS);
        mUndo.run();
        mWatched.onProgressSaved(played(item, 100)); // the closing player saves once more
        passAll();
        assertTrue(onDisk(item));
        assertEquals(1, mMessages);
    }

    @Test
    public void seekingBackKeepsIt() throws Exception {
        DownloadItem item = download("a", 720);
        mOpen = "a";
        mWatched.onProgressSaved(played(item, 97));
        mWatched.onProgressSaved(played(item, 20));
        mOpen = null;
        mWatched.sweepSoon();
        passAll();
        assertTrue(onDisk(item));
    }

    @Test
    public void reopenedDuringTheUndoTimeWaitsUntilLeftAgain() throws Exception {
        DownloadItem item = download("a", 720);
        mWatched.onProgressSaved(played(item, 97));
        pass(WatchedDownloads.SETTLE_MS);
        mOpen = "a";
        pass(WatchedDownloads.GRACE_MS);
        assertTrue(onDisk(item));

        mOpen = null;
        mWatched.sweepSoon();
        passAll();
        assertFalse(onDisk(item));
    }

    @Test
    public void appClosedAtTheEndDeletesOnTheNextStart() throws Exception {
        DownloadItem item = download("a", 720);
        // The old process: its player never closed before it was gone.
        new WatchedDownloads(mContext, id -> true, Runnable::run).onProgressSaved(played(item, 100));
        passAll();
        assertTrue(onDisk(item));

        restarted().sweepSoon();
        passAll();
        assertFalse(onDisk(item));
    }

    @Test
    public void turningItOffForgetsTheMarks() throws Exception {
        DownloadItem item = download("a", 720);
        mWatched.onProgressSaved(played(item, 100));
        pass(WatchedDownloads.SETTLE_MS);
        DownloadPrefs.setDeleteWatchedEnabled(mContext, false);
        pass(WatchedDownloads.GRACE_MS);
        assertTrue(onDisk(item));
    }

    @Test
    public void audioStaysAndStreamingCountsForTheVideoCopy() throws Exception {
        DownloadItem audio = download("a", DownloadOptions.QUALITY_AUDIO);
        DownloadItem video = download("a", 720);
        DownloadItem other = download("b", 720);

        mWatched.onProgressSaved(played(audio, 100));
        passAll();
        assertTrue("listening isn't watching the video copy", onDisk(video));

        Video streamed = played(video, 100);
        streamed.localUri = null;
        mWatched.onProgressSaved(streamed);
        passAll();
        assertFalse(onDisk(video));
        assertTrue(onDisk(audio));
        assertNotNull(mRegistry.find(other.id));
    }

    @Test
    public void theQueueStreamsADeletedVideo() throws Exception {
        DownloadItem item = download("a", 720);
        Video queued = played(item, 100);
        queued.downloadId = item.id;
        Playlist.instance().add(queued);
        mWatched.onProgressSaved(queued);
        passAll();
        assertFalse(queued.isLocal());
        assertFalse(queued.isPendingDownload());
    }
}
