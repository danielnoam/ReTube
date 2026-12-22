package com.newtube.mobile.ui.playback;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.SubtitleStyle;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.common.Motion;

import java.util.List;

/**
 * The player's "Caption style &amp; size" sheet: style swatches, a slider for the size and one for
 * the distance from the bottom, and the per-channel switch, all without scrolling.
 *
 * <p>Every change shows at once on the caption being played ({@code Media3SubtitleManager} listens
 * to {@link PlayerData}), so the sheet leaves the video undimmed and, where it covers the captions
 * (a phone held sideways), lifts them above itself while it is open ({@link #lift}).</p>
 *
 * <p>The sliders step through the very options Settings › Captions lists
 * ({@link AppDialogUtil}), so both screens always offer, and store, the same values.</p>
 */
final class CaptionStyleSheet {
    /** 1.0x and 10%, what a new install has ({@code PlayerData}). */
    @VisibleForTesting static final int DEFAULT_SIZE_INDEX = 9;
    @VisibleForTesting static final int DEFAULT_POSITION_INDEX = 4;

    /** Space kept between the sheet and a caption lifted above it. */
    private static final int LIFT_GAP_DP = 8;

    private final Context mContext;
    private final PlayerData mPlayerData;
    @Nullable private final View mCaptions;
    private final BottomSheetDialog mDialog;
    private final View mContent;

    private CaptionStyleSheet(Context context, @Nullable View captions, boolean sideBySide) {
        mContext = context;
        mPlayerData = PlayerData.instance(context);
        mCaptions = captions;
        mDialog = new BottomSheetDialog(context);
        mContent = LayoutInflater.from(context).inflate(R.layout.sheet_mobile_caption_style, null);
        mDialog.setContentView(mContent);

        bindStyles(mContent.findViewById(R.id.caption_style_swatches));
        bindSlider(R.id.caption_style_size, R.string.mobile_settings_caption_size,
                AppDialogUtil.createSubtitleSizeCategory(context).options,
                sizeIndex(mPlayerData.getSubtitleScale()), DEFAULT_SIZE_INDEX);
        bindSlider(R.id.caption_style_position, R.string.mobile_captions_position,
                AppDialogUtil.createSubtitlePositionCategory(context).options,
                positionIndex(mPlayerData.getSubtitlePosition()), DEFAULT_POSITION_INDEX);
        SwitchMaterial perChannel = mContent.findViewById(R.id.caption_style_per_channel);
        perChannel.setChecked(mPlayerData.isSubtitlesPerChannelEnabled());
        perChannel.setOnCheckedChangeListener((v, on) -> mPlayerData.setSubtitlesPerChannelEnabled(on));
        if (sideBySide) {
            arrangeSideBySide();
        }

        Window window = mDialog.getWindow();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        keepCaptionsAbove();
    }

    /**
     * @param captions   the view the captions are drawn in, kept in sight while the sheet is open
     * @param sideBySide swatches and switch next to the sliders, for a phone held sideways
     * @return the sheet, not shown yet
     */
    static BottomSheetDialog create(Context context, @Nullable View captions, boolean sideBySide) {
        return new CaptionStyleSheet(context, captions, sideBySide).mDialog;
    }

    // ---------------------------------------------------------------------------------------------
    // Controls
    // ---------------------------------------------------------------------------------------------

    private void bindStyles(LinearLayout row) {
        SubtitleStyle current = mPlayerData.getSubtitleStyle();
        for (SubtitleStyle style : mPlayerData.getSubtitleStyles()) {
            View swatch = LayoutInflater.from(mContext).inflate(R.layout.item_mobile_caption_swatch, row, false);
            TextView sample = swatch.findViewById(R.id.caption_swatch_sample);
            if (style.isSystem()) {
                bindSystemSample(swatch.findViewById(R.id.caption_swatch_box), sample);
            } else {
                sample.setTextColor(ContextCompat.getColor(mContext, style.subsColorResId));
                sample.setBackgroundColor(ContextCompat.getColor(mContext, style.backgroundColorResId));
                sample.setShadowLayer(dp(1), 0, dp(1), Color.BLACK);
            }
            sample.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            swatch.setContentDescription(mContext.getString(style.nameResId));
            swatch.setSelected(style == current);
            swatch.setOnClickListener(v -> {
                mPlayerData.setSubtitleStyle(style);
                for (int i = 0; i < row.getChildCount(); i++) {
                    row.getChildAt(i).setSelected(row.getChildAt(i) == v);
                }
            });
            row.addView(swatch);
        }
    }

    /** Android's own caption style has no colours to show: a plain box that says so. */
    private void bindSystemSample(View box, TextView sample) {
        ViewCompat.setBackgroundTintList(box, ColorStateList.valueOf(
                ContextCompat.getColor(mContext, R.color.mobile_color_divider)));
        sample.setText(R.string.mobile_captions_style_system);
        sample.setTextColor(ContextCompat.getColor(mContext, R.color.mobile_color_on_surface));
        sample.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
        sample.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                sample, 7, 12, 1, TypedValue.COMPLEX_UNIT_DIP);
    }

    @SuppressLint("ClickableViewAccessibility") // the reset is an accessibility action too
    private void bindSlider(int rowId, int labelRes, List<OptionItem> options, int index, int defaultIndex) {
        View row = mContent.findViewById(rowId);
        SeekBar bar = row.findViewById(R.id.caption_slider_bar);
        TextView value = row.findViewById(R.id.caption_slider_value);
        ((TextView) row.findViewById(R.id.caption_slider_label)).setText(labelRes);
        bar.setContentDescription(mContext.getString(labelRes));
        bar.setMax(options.size() - 1);
        bar.setProgress(index);
        showValue(bar, value, options.get(index));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                OptionItem option = options.get(progress);
                option.onSelect(true); // stores it, and the caption on screen follows
                showValue(bar, value, option);
                updateLift();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        boolean[] resetting = new boolean[1];
        GestureDetector detector = new GestureDetector(mContext, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                resetting[0] = true;
                bar.setProgress(defaultIndex);
                return true;
            }
        });
        detector.setIsLongpressEnabled(false);
        bar.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                resetting[0] = false;
            }
            detector.onTouchEvent(event);
            // The second tap resets; let through, it would move the thumb under the finger again.
            return resetting[0];
        });
        ViewCompat.addAccessibilityAction(bar, mContext.getString(R.string.mobile_captions_reset), (v, args) -> {
            bar.setProgress(defaultIndex);
            return true;
        });
    }

    private static void showValue(SeekBar bar, TextView value, OptionItem option) {
        value.setText(option.getTitle());
        ViewCompat.setStateDescription(bar, option.getTitle());
    }

    /** Swatches over the switch on one side, the two sliders on the other. */
    private void arrangeSideBySide() {
        LinearLayout columns = mContent.findViewById(R.id.caption_style_columns);
        View swatches = mContent.findViewById(R.id.caption_style_swatches);
        View sliders = mContent.findViewById(R.id.caption_style_sliders);
        View perChannel = mContent.findViewById(R.id.caption_style_per_channel);
        LinearLayout start = new LinearLayout(mContext);
        start.setOrientation(LinearLayout.VERTICAL);
        columns.removeAllViews();
        start.addView(swatches);
        start.addView(perChannel);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.addView(start, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        columns.addView(sliders, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** The step a stored size is on (or the nearest one). */
    @VisibleForTesting
    static int sizeIndex(float scale) {
        return clamp(Math.round(scale * 10) - 1, 19);
    }

    /** The step a stored distance from the bottom is on (or the nearest one). */
    @VisibleForTesting
    static int positionIndex(float position) {
        return clamp(Math.round(position * 40), 40);
    }

    private static int clamp(int index, int last) {
        return Math.max(0, Math.min(last, index));
    }

    // ---------------------------------------------------------------------------------------------
    // Captions above the sheet
    // ---------------------------------------------------------------------------------------------

    private void keepCaptionsAbove() {
        if (mCaptions == null) {
            return;
        }
        // Before each frame, not on layout: the sheet's behavior moves it into place only after its
        // content is laid out, and moves it again without a layout while it is dragged down.
        ViewTreeObserver.OnPreDrawListener follow = () -> {
            updateLift();
            return true;
        };
        mContent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {
                v.getViewTreeObserver().addOnPreDrawListener(follow);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                v.getViewTreeObserver().removeOnPreDrawListener(follow);
                mCaptions.animate().translationY(0).setDuration(Motion.EXIT_MS).start();
            }
        });
    }

    private void updateLift() {
        if (mCaptions == null || !mContent.isAttachedToWindow() || !mCaptions.isAttachedToWindow()) {
            return;
        }
        int[] sheet = new int[2];
        int[] captions = new int[2];
        mContent.getLocationOnScreen(sheet);
        mCaptions.getLocationOnScreen(captions);
        float captionsBottom = captions[1] - mCaptions.getTranslationY() + mCaptions.getHeight();
        float covered = captionsBottom - sheet[1];
        float translation = -lift(covered > 0 ? covered + dp(LIFT_GAP_DP) : 0, mPlayerData.getSubtitlePosition());
        if (translation != mCaptions.getTranslationY()) {
            mCaptions.animate().cancel();
            mCaptions.setTranslationY(translation);
        }
    }

    /**
     * How far to raise the captions when the sheet covers the bottom {@code covered} pixels of the
     * video. The position slider's whole range is squeezed into what is left above the sheet: 0%
     * sits right on it, 100% stays at the top, and every step in between still moves the caption.
     */
    @VisibleForTesting
    static float lift(float covered, float position) {
        return Math.max(0, covered) * (1 - Math.max(0, Math.min(1, position)));
    }

    private int dp(int value) {
        return Math.round(value * mContext.getResources().getDisplayMetrics().density);
    }
}
