package com.newtube.mobile.ui.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.tv.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.List;

/** The player's caption style sheet: same values as Settings, applied at once, reset by a double tap. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class, qualifiers = "w390dp-h844dp-xhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
public class CaptionStyleSheetTest {
    private Activity mActivity;
    private PlayerData mData;

    @Before
    public void setUp() {
        mActivity = Robolectric.buildActivity(Activity.class).get();
        mActivity.setTheme(R.style.Theme_NewTube_Player);
        Robolectric.flushForegroundThreadScheduler();
        mData = PlayerData.instance(mActivity);
        mData.setSubtitleScale(1.0f);
        mData.setSubtitlePosition(0.1f);
        mData.setSubtitlesPerChannelEnabled(false);
    }

    @Test
    public void theDefaultsAreTheStepsTheyClaimToBe() {
        assertEquals("1.0x", sizes().get(CaptionStyleSheet.DEFAULT_SIZE_INDEX).getTitle().toString());
        assertEquals(CaptionStyleSheet.DEFAULT_SIZE_INDEX, CaptionStyleSheet.sizeIndex(1.0f));
        assertEquals("10%", positions().get(CaptionStyleSheet.DEFAULT_POSITION_INDEX).getTitle().toString());
        assertEquals(CaptionStyleSheet.DEFAULT_POSITION_INDEX, CaptionStyleSheet.positionIndex(0.1f));
    }

    @Test
    public void everyValueSettingsCanStoreHasItsOwnStep() {
        List<OptionItem> sizes = sizes();
        assertEquals(20, sizes.size());
        for (int i = 0; i < sizes.size(); i++) {
            sizes.get(i).onSelect(true);
            assertEquals(i, CaptionStyleSheet.sizeIndex(mData.getSubtitleScale()));
        }
        List<OptionItem> positions = positions();
        assertEquals(41, positions.size());
        for (int i = 0; i < positions.size(); i++) {
            positions.get(i).onSelect(true);
            assertEquals(i, CaptionStyleSheet.positionIndex(mData.getSubtitlePosition()));
        }
    }

    @Test
    public void aValueOutsideTheStepsTakesTheNearest() {
        assertEquals(0, CaptionStyleSheet.sizeIndex(0f));
        assertEquals(19, CaptionStyleSheet.sizeIndex(3f));
        assertEquals(0, CaptionStyleSheet.positionIndex(-1f));
        assertEquals(40, CaptionStyleSheet.positionIndex(2f));
    }

    @Test
    public void openingChangesNothingStored() {
        mData.setSubtitleScale(1.4f);
        mData.setSubtitlePosition(0.25f);
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, false);

        assertEquals(1.4f, mData.getSubtitleScale(), 0);
        assertEquals(0.25f, mData.getSubtitlePosition(), 0);
        assertEquals("1.4x", value(sheet, R.id.caption_style_size));
        assertEquals("25%", value(sheet, R.id.caption_style_position));
    }

    @Test
    public void aSliderStoresItsStepAtOnce() {
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, false);
        bar(sheet, R.id.caption_style_size).setProgress(14);
        bar(sheet, R.id.caption_style_position).setProgress(11);

        assertEquals(1.5f, mData.getSubtitleScale(), 0.0001f);
        assertEquals("1.5x", value(sheet, R.id.caption_style_size));
        assertEquals(0.275f, mData.getSubtitlePosition(), 0.0001f);
        assertEquals("27.5%", value(sheet, R.id.caption_style_position));
    }

    @Test
    public void aDoubleTapPutsTheDefaultBack() {
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, false);
        SeekBar bar = bar(sheet, R.id.caption_style_size);
        bar.layout(0, 0, 400, 96);
        bar.setProgress(3);

        tap(bar, 380);
        assertTrue("one tap moves the slider", bar.getProgress() > 9);
        SystemClock.sleep(100);
        tap(bar, 380);

        assertEquals(CaptionStyleSheet.DEFAULT_SIZE_INDEX, bar.getProgress());
        assertEquals(1.0f, mData.getSubtitleScale(), 0.0001f);
    }

    @Test
    public void aStyleIsPickedAndMarked() {
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, false);
        LinearLayout row = sheet.findViewById(R.id.caption_style_swatches);
        assertEquals(mData.getSubtitleStyles().size(), row.getChildCount());

        row.getChildAt(5).performClick();

        assertEquals(mData.getSubtitleStyles().get(5), mData.getSubtitleStyle());
        for (int i = 0; i < row.getChildCount(); i++) {
            assertEquals(i == 5, row.getChildAt(i).isSelected());
        }
    }

    @Test
    public void theSwitchIsThePerChannelSetting() {
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, true);
        SwitchMaterial perChannel = sheet.findViewById(R.id.caption_style_per_channel);
        assertFalse(perChannel.isChecked());
        perChannel.performClick();
        assertTrue(mData.isSubtitlesPerChannelEnabled());
    }

    @Test
    public void theVideoIsNotDimmed() {
        BottomSheetDialog sheet = CaptionStyleSheet.create(mActivity, null, false);
        assertEquals(0, sheet.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

    @Test
    public void captionsAreLiftedOnlyWhenCovered() {
        assertEquals(0f, CaptionStyleSheet.lift(-50, 0.1f), 0);
        assertEquals(200f, CaptionStyleSheet.lift(200, 0f), 0);
        assertEquals(180f, CaptionStyleSheet.lift(200, 0.1f), 0.001f);
        assertEquals(0f, CaptionStyleSheet.lift(200, 1f), 0);
    }

    @Test
    public void aSheetBelowTheVideoLeavesTheCaptionsWhereTheyAre() {
        assertEquals(0f, liftOver(200), 0);
    }

    @Test
    public void aSheetOverTheVideoRaisesTheCaptions() {
        assertTrue(liftOver(ViewGroup.LayoutParams.MATCH_PARENT) < 0);
    }

    /** Opens the sheet over a video {@code height} pixels tall; how far its captions moved. */
    private float liftOver(int height) {
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class);
        Activity activity = controller.get();
        activity.setTheme(R.style.Theme_NewTube_Player);
        controller.setup();
        View captions = new View(activity);
        FrameLayout root = new FrameLayout(activity);
        root.addView(captions, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        activity.setContentView(root);
        BottomSheetDialog sheet = CaptionStyleSheet.create(activity, captions, false);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.show();
        shadowOf(Looper.getMainLooper()).idle();
        sheet.getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw();
        return captions.getTranslationY();
    }

    private List<OptionItem> sizes() {
        return AppDialogUtil.createSubtitleSizeCategory(mActivity).options;
    }

    private List<OptionItem> positions() {
        return AppDialogUtil.createSubtitlePositionCategory(mActivity).options;
    }

    private static SeekBar bar(BottomSheetDialog sheet, int rowId) {
        return sheet.findViewById(rowId).findViewById(R.id.caption_slider_bar);
    }

    private static String value(BottomSheetDialog sheet, int rowId) {
        return ((TextView) sheet.findViewById(rowId).findViewById(R.id.caption_slider_value)).getText().toString();
    }

    private static void tap(View view, float x) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, 40, 0);
        view.dispatchTouchEvent(down);
        down.recycle();
        MotionEvent up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, x, 40, 0);
        view.dispatchTouchEvent(up);
        up.recycle();
    }
}
