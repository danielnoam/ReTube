package com.newtube.mobile.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.newtube.mobile.update.TestBuilds;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** Settings > About > Test builds: each state's colour, the buttons at the row's end, the list while it refreshes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class TestBuildPagesTest {
    private final Context mContext = RuntimeEnvironment.getApplication();

    @Before
    public void setUp() {
        download(TestBuilds.Dl.DOWNLOADING, 42, 100);
    }

    @After
    public void tearDown() {
        download(TestBuilds.Dl.NONE, 0, 0);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlTag", null);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBuilds", new ArrayList<>());
        ReflectionHelpers.setStaticField(TestBuilds.class, "sLoad", TestBuilds.Load.IDLE);
    }

    @Test
    @Config(qualifiers = "night")
    public void downloadingIsOrangeOnTheDarkPage() {
        assertOnlyProgressIs(0xFFFF9800, "Downloading… 42%");
    }

    @Test
    @Config(qualifiers = "notnight")
    public void downloadingIsADarkerOrangeOnTheLightPage() {
        assertOnlyProgressIs(0xFFC25100, "Downloading… 42%");
    }

    @Test
    @Config(qualifiers = "night")
    public void downloadingWithoutAKnownSizeIsOrangeToo() {
        download(TestBuilds.Dl.DOWNLOADING, 3 * 1024 * 1024, 0);
        assertOnlyProgressIs(0xFFFF9800, "Downloading… 3 MB");
    }

    @Test
    public void otherBuildsAndStatesKeepTheSummaryColour() {
        assertEquals(0, spans(summary("test-other")).length);
        assertTrue(summary("test-other").toString().endsWith("\nTap to download · 49 MB"));
    }

    @Test
    @Config(qualifiers = "night")
    public void downloadedIsGreenAndFailedIsRed() {
        download(TestBuilds.Dl.READY, 100, 100);
        assertOnlyProgressIs(0xFF66BB6A, "Downloaded, tap to install");
        download(TestBuilds.Dl.FAILED, 50, 100);
        assertOnlyProgressIs(0xFFFF7B72, "Download failed, tap to try again");
    }

    @Test
    public void anOlderCommitsDownloadIsNotThisBuild() {
        download(TestBuilds.Dl.READY, 100, 100);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlCommit", "0000000");
        assertTrue(summary("test-fix-x").toString().endsWith("Tap to download · 49 MB"));
    }

    @Test
    public void onlyTheDownloadingRowHasCancelAndEveryBuildHasDetails() {
        list(TestBuilds.Load.READY);
        List<SettingsRow> rows = TestBuildPages.testBuilds(mContext).rows;
        assertEquals(2, rows.get(1).endButtons.size());
        assertEquals("Cancel the download", rows.get(1).endButtons.get(0).description);
        assertEquals(1, rows.get(2).endButtons.size());
        rows.get(1).endButtons.get(0).action.run(new android.view.View(mContext));
    }

    @Test
    public void theListStaysWhileItRefreshesOrCantBeReached() {
        for (TestBuilds.Load load : TestBuilds.Load.values()) {
            list(load);
            int builds = 0;
            for (SettingsRow row : TestBuildPages.testBuilds(mContext).rows) {
                builds += "Fix the thing".contentEquals(row.title) ? 1 : 0;
            }
            assertEquals(load.name(), 2, builds);
        }
    }

    private static void list(TestBuilds.Load load) {
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBuilds", new ArrayList<>(Arrays.asList(build("test-fix-x"), build("test-other"))));
        ReflectionHelpers.setStaticField(TestBuilds.class, "sLoad", load);
    }

    private void assertOnlyProgressIs(int color, String progress) {
        CharSequence text = summary("test-fix-x");
        ForegroundColorSpan[] spans = spans(text);
        assertEquals(1, spans.length);
        assertEquals(color, spans[0].getForegroundColor());
        Spanned spanned = (Spanned) text;
        assertEquals(progress, text.subSequence(spanned.getSpanStart(spans[0]), spanned.getSpanEnd(spans[0])).toString());
        assertTrue(text.toString().startsWith("#31 · fix/x · abc1234\nBuilt "));
    }

    private static ForegroundColorSpan[] spans(CharSequence text) {
        return text instanceof Spanned ? ((Spanned) text).getSpans(0, text.length(), ForegroundColorSpan.class)
                : new ForegroundColorSpan[0];
    }

    private CharSequence summary(String tag) {
        return TestBuildPages.rowSummary(mContext, build(tag), false);
    }

    private static TestBuilds.Build build(String tag) {
        return ReflectionHelpers.callConstructor(TestBuilds.Build.class,
                ClassParameter.from(String.class, tag), ClassParameter.from(String.class, "Fix the thing"),
                ClassParameter.from(String.class, "fix/x"), ClassParameter.from(String.class, "abc1234def"),
                ClassParameter.from(String.class, "31"), ClassParameter.from(String.class, "1.18.0-1-test.abc1234"),
                ClassParameter.from(int.class, 1180001), ClassParameter.from(String.class, "https://example.com/a.apk"),
                ClassParameter.from(long.class, 48_722_071L), ClassParameter.from(long.class, 1_790_000_000_000L));
    }

    private static void download(TestBuilds.Dl state, long bytes, long total) {
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDl", state);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlTag", "test-fix-x");
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlCommit", "abc1234def");
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBytes", bytes);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sTotal", total);
    }
}
