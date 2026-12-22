package com.newtube.mobile.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.newtube.mobile.update.TestBuilds;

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

/** Settings > About > Test builds: the progress of the build being downloaded is orange, nothing else is. */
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
        assertFalse(summary("test-other") instanceof Spanned && spans(summary("test-other")).length > 0);
        for (TestBuilds.Dl state : new TestBuilds.Dl[] {TestBuilds.Dl.READY, TestBuilds.Dl.FAILED}) {
            download(state, 100, 100);
            assertEquals(0, spans(summary("test-fix-x")).length);
        }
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
                ClassParameter.from(long.class, 100L), ClassParameter.from(long.class, 1_790_000_000_000L));
    }

    private static void download(TestBuilds.Dl state, long bytes, long total) {
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDl", state);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlTag", "test-fix-x");
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBytes", bytes);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sTotal", total);
    }
}
