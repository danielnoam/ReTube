package com.newtube.mobile.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** A test build's download, against a local server that sends half the APK and waits to send the rest. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class TestBuildDownloadTest {
    private static final int HALF = 600 * 1024;

    private final Application mContext = RuntimeEnvironment.getApplication();
    private final CountDownLatch mRest = new CountDownLatch(1);
    private ServerSocket mServer;
    private TestBuilds.Build mBuild;

    @Before
    public void setUp() throws Exception {
        mServer = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(this::serve);
        thread.setDaemon(true);
        thread.start();
        mBuild = new TestBuilds.Build("test-x", "Fix the thing", "x", "abc", "1", "1.18.0-1-test.abc", 1180001,
                "http://127.0.0.1:" + mServer.getLocalPort() + "/a.apk", 2 * HALF, 0);
    }

    @After
    public void tearDown() throws Exception {
        mRest.countDown();
        TestBuilds.setListener(null);
        TestBuilds.cancelDownload();
        mServer.close();
    }

    private void serve() {
        try {
            while (true) {
                Socket socket = mServer.accept();
                Thread thread = new Thread(() -> {
                    try (Socket s = socket) {
                        InputStream in = s.getInputStream();
                        in.read(new byte[4096]);
                        OutputStream out = s.getOutputStream();
                        out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + 2 * HALF + "\r\nConnection: close\r\n\r\n").getBytes());
                        out.write(new byte[HALF]);
                        out.flush();
                        mRest.await(20, TimeUnit.SECONDS);
                        out.write(new byte[HALF]);
                        out.flush();
                    } catch (Exception ignored) {
                        // the client hung up: a cancelled download
                    }
                });
                thread.setDaemon(true);
                thread.start();
            }
        } catch (Exception ignored) {
            // closed
        }
    }

    @Test
    public void cancelStopsAStalledDownloadAndANewOneCanStart() {
        TestBuilds.download(mContext, mBuild);
        await(() -> TestBuilds.dlBytes() > 0);
        TestBuilds.cancelDownload();
        assertEquals(TestBuilds.Dl.NONE, TestBuilds.dlStateOf(mBuild));

        // The server never sent the rest: the new download must not wait for the old one.
        TestBuilds.download(mContext, mBuild);
        await(() -> TestBuilds.dlBytes() > 0);
        assertEquals(TestBuilds.Dl.DOWNLOADING, TestBuilds.dlStateOf(mBuild));
        mRest.countDown();
        await(() -> TestBuilds.dlState() != TestBuilds.Dl.DOWNLOADING);
        assertEquals(TestBuilds.Dl.READY, TestBuilds.dlStateOf(mBuild));
        assertTrue(new File(mContext.getCacheDir(), "test-builds/build.apk").length() == 2 * HALF);
    }

    @Test
    public void theNotificationFollowsTheDownloadAndSaysWhenItIsDone() {
        TestBuilds.download(mContext, mBuild); // no page on screen
        Intent started = shadowOf(mContext).getNextStartedService();
        assertEquals(TestBuildDownloadService.class.getName(), started.getComponent().getClassName());
        ServiceController<TestBuildDownloadService> service = Robolectric.buildService(TestBuildDownloadService.class, started)
                .create().startCommand(0, 1);
        Notification progress = shadowOf(service.get()).getLastForegroundNotification();
        assertEquals("Fix the thing", progress.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("Cancel", progress.actions[0].title);

        mRest.countDown();
        await(() -> TestBuilds.dlState() == TestBuilds.Dl.READY);
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        Notification done = shadowOf((NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE)).getNotification(0x4E5504);
        assertNotNull(done);
        assertEquals("Downloaded, tap to install", done.extras.getString(Notification.EXTRA_TITLE));
        service.destroy();
    }

    @Test
    public void cancelInTheNotificationCancels() {
        TestBuilds.download(mContext, mBuild);
        ServiceController<TestBuildDownloadService> service = Robolectric.buildService(TestBuildDownloadService.class,
                new Intent("com.newtube.mobile.update.CANCEL_TEST_BUILD")).create().startCommand(0, 1);
        assertEquals(TestBuilds.Dl.NONE, TestBuilds.dlState());
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        assertNull(shadowOf((NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE)).getNotification(0x4E5504));
        service.destroy();
    }

    private static void await(BooleanSupplier condition) {
        long end = System.currentTimeMillis() + 10_000;
        while (!condition.getAsBoolean()) {
            assertTrue("timed out", System.currentTimeMillis() < end);
            ShadowLooper.idleMainLooper();
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }
}
