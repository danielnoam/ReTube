package com.newtube.mobile.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.update.TestBuilds;
import com.newtube.mobile.update.TestChecks;
import com.newtube.mobile.update.TestNotes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** A test build's sheet: a checkbox for each expected result that keeps its tick, and the button's states. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class, qualifiers = "w390dp-h844dp-night-xhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
public class TestBuildSheetTest {
    private static final String BODY = "## What to test\nInstall this build first.\n\n1. **Open it**\n   - Tap the arrow\n"
            + "   - [ ] It slides up\n2. **Cancel**\n   - [ ] It stops\n   - [ ] It can start again\n";

    private Activity mActivity;

    @Before
    public void setUp() {
        mActivity = Robolectric.buildActivity(Activity.class).get();
        mActivity.setTheme(R.style.Theme_NewTube);
    }

    @After
    public void tearDown() {
        download(TestBuilds.Dl.NONE, null, "");
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBuilds", new ArrayList<>());
    }

    @Test
    public void everyExpectedResultHasACheckboxThatKeepsItsTick() {
        View sheet = open(build("test-a", "aaa1111"), BODY);
        List<CheckBox> checks = checks(sheet);
        assertEquals(3, checks.size());
        assertEquals("It stops", checks.get(1).getText().toString());
        assertNull("the theme paints over the tick", checks.get(1).getButtonTintList());
        assertEquals("Install this build first.", ((TextView) sheet.findViewById(R.id.test_build_intro)).getText().toString());
        checks.get(1).performClick();

        assertEquals(Arrays.asList(false, true, false), ticks(open(build("test-a", "aaa1111"), BODY)));
        // The description was edited meanwhile: the tick goes with its words
        assertEquals(Arrays.asList(false, false, true), ticks(open(build("test-a", "aaa1111"),
                BODY.replace("2. **Cancel**", "2. **New**\n   - [ ] It is new\n3. **Cancel**"))).subList(0, 3));

        checks(open(build("test-a", "aaa1111"), BODY)).get(1).performClick();
        assertEquals(Arrays.asList(false, false, false), ticks(open(build("test-a", "aaa1111"), BODY)));
    }

    @Test
    public void aNewerBuildStartsUntickedAndOldTicksAreDropped() {
        TestBuilds.Build old = build("test-a", "aaa1111"), other = build("test-b", "bbb2222"), gone = build("test-c", "ccc3333");
        for (TestBuilds.Build build : Arrays.asList(old, other, gone)) {
            TestChecks.set(mActivity, build, "x", true);
        }
        TestBuilds.Build newer = build("test-a", "ddd4444");
        assertEquals(Arrays.asList(false, false, false), ticks(open(newer, BODY)));
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBuilds", new ArrayList<>(Arrays.asList(newer, other)));
        TestChecks.set(mActivity, newer, "x", true);
        assertTrue(TestChecks.ticked(mActivity, old).isEmpty());
        assertTrue(TestChecks.ticked(mActivity, gone).isEmpty());
        assertFalse(TestChecks.ticked(mActivity, other).isEmpty());
        assertFalse(TestChecks.ticked(mActivity, newer).isEmpty());
    }

    @Test
    public void aDescriptionWithoutStepsIsShownAsText() {
        View sheet = open(build("test-a", "aaa1111"), "## What to test\n1. Tap it: it stops.");
        assertTrue(checks(sheet).isEmpty());
        assertEquals("1. Tap it: it stops.", ((TextView) sheet.findViewById(R.id.test_build_what)).getText().toString());
    }

    @Test
    public void theButtonFollowsTheDownload() {
        TestBuilds.Build build = build("test-a", "aaa1111");
        assertEquals("Download · 49 MB", TestBuildPages.sheetAction(mActivity, build).text);
        download(TestBuilds.Dl.DOWNLOADING, "test-a", "aaa1111");
        assertEquals("Cancel download · 42%", TestBuildPages.sheetAction(mActivity, build).text);
        assertFalse(TestBuildPages.sheetAction(mActivity, build("test-b", "bbb2222")).enabled);
        download(TestBuilds.Dl.READY, "test-a", "aaa1111");
        assertEquals("Install", TestBuildPages.sheetAction(mActivity, build).text);
        assertEquals("Download · 49 MB", TestBuildPages.sheetAction(mActivity, build("test-a", "ddd4444")).text);
        download(TestBuilds.Dl.FAILED, "test-a", "aaa1111");
        assertEquals("Download failed, try again", TestBuildPages.sheetAction(mActivity, build).text);
        assertNull(TestBuildPages.sheetAction(mActivity, build("test-a", "aaa1111", null)));
    }

    private View open(TestBuilds.Build build, String body) {
        TestBuildSheet sheet = new TestBuildSheet(mActivity, build, () -> { });
        sheet.show(ReflectionHelpers.<TestNotes>callStaticMethod(TestNotes.class, "parse", ClassParameter.from(String.class, body)));
        return ReflectionHelpers.<BottomSheetDialog>getField(sheet, "mDialog").findViewById(R.id.test_build_steps).getRootView();
    }

    private static List<Boolean> ticks(View sheet) {
        List<Boolean> out = new ArrayList<>();
        for (CheckBox check : checks(sheet)) {
            out.add(check.isChecked());
        }
        return out;
    }

    private static List<CheckBox> checks(View view) {
        List<CheckBox> out = new ArrayList<>();
        if (view instanceof CheckBox) {
            out.add((CheckBox) view);
        } else if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                out.addAll(checks(((ViewGroup) view).getChildAt(i)));
            }
        }
        return out;
    }

    private static TestBuilds.Build build(String tag, String commit) {
        return build(tag, commit, "https://example.com/a.apk");
    }

    private static TestBuilds.Build build(String tag, String commit, String apk) {
        return ReflectionHelpers.callConstructor(TestBuilds.Build.class,
                ClassParameter.from(String.class, tag), ClassParameter.from(String.class, "Fix the thing"),
                ClassParameter.from(String.class, "fix/x"), ClassParameter.from(String.class, commit),
                ClassParameter.from(String.class, "31"), ClassParameter.from(String.class, "1.18.0-1-test." + commit),
                ClassParameter.from(int.class, 1180001), ClassParameter.from(String.class, apk),
                ClassParameter.from(long.class, 48_722_071L), ClassParameter.from(long.class, 1_790_000_000_000L));
    }

    private static void download(TestBuilds.Dl state, String tag, String commit) {
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDl", state);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlTag", tag);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sDlCommit", commit);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sBytes", 42L);
        ReflectionHelpers.setStaticField(TestBuilds.class, "sTotal", 100L);
    }
}
