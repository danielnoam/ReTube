package com.newtube.mobile.summary;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;

import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.settings.MobileSettingsActivity;
import com.newtube.mobile.ui.settings.SettingsPages;

import io.reactivex.rxjava3.disposables.Disposable;

/**
 * The AI summary of one video, as a bottom sheet.
 *
 * <ul>
 *     <li>{@link SummaryPrompt#MODE_SHORT}, from a card's menu: which video, a few lines and a
 *     "Worth watching if" box, then Close / Watch. The video isn't playing, so its captions come
 *     through the speculative format-info path and nothing about the player moves;</li>
 *     <li>{@link SummaryPrompt#MODE_FULL}, from the watch page's Summary pill: an overview, key
 *     points whose times seek the player (the sheet stays open, the video plays above it), and
 *     a bottom line.</li>
 * </ul>
 *
 * <p>The request starts when the sheet is created and is dropped when it closes. Failures say
 * what happened and offer the one thing that helps: Settings for a key or model problem, Try
 * again for a network or quota one.</p>
 */
public final class SummarySheet {
    /** Seeks the player; the full summary's times call it. */
    public interface Seeker {
        void seekTo(long positionMs);
    }

    private static final long PULSE_MS = 800;

    private final Activity mActivity;
    private final Video mVideo;
    private final int mMode;
    @Nullable private final Seeker mSeeker;
    private final BottomSheetDialog mDialog;

    private final View mLoading;
    private final TextView mBody;
    private final TextView mWorth;
    private final View mPointsHeader;
    private final ViewGroup mPoints;
    private final View mBottomHeader;
    private final TextView mBottom;
    private final View mError;
    private final TextView mErrorText;
    private final TextView mErrorAction;
    private final TextView mFooter;
    private final NestedScrollView mScroll;

    @Nullable private Disposable mRequest;
    @Nullable private ObjectAnimator mPulse;

    private SummarySheet(Activity activity, Video video, int mode, @Nullable Seeker seeker, BottomSheetDialog dialog,
                         View content) {
        mActivity = activity;
        mVideo = video;
        mMode = mode;
        mSeeker = seeker;
        mDialog = dialog;
        mLoading = content.findViewById(R.id.summary_loading);
        mBody = content.findViewById(R.id.summary_body);
        mWorth = content.findViewById(R.id.summary_worth);
        mPointsHeader = content.findViewById(R.id.summary_points_header);
        mPoints = content.findViewById(R.id.summary_points);
        mBottomHeader = content.findViewById(R.id.summary_bottom_header);
        mBottom = content.findViewById(R.id.summary_bottom);
        mError = content.findViewById(R.id.summary_error);
        mErrorText = content.findViewById(R.id.summary_error_text);
        mErrorAction = content.findViewById(R.id.summary_error_action);
        mFooter = content.findViewById(R.id.summary_footer);
        mScroll = content.findViewById(R.id.summary_scroll);
    }

    /**
     * The sheet, with its request already on the way; the caller shows it.
     *
     * @param maxHeightPx caps the sheet (0 = no cap), e.g. to stop under the video
     * @param seeker      the player, for the full summary's times; null leaves them plain
     * @param onWatch     short mode's Watch button; null hides it
     */
    @NonNull
    public static BottomSheetDialog create(@NonNull Activity activity, @NonNull Video video, int mode, int maxHeightPx,
                                           @Nullable Seeker seeker, @Nullable Runnable onWatch) {
        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        View content = LayoutInflater.from(activity).inflate(R.layout.sheet_mobile_summary, null);
        dialog.setContentView(content);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        if (maxHeightPx > 0) {
            behavior.setMaxHeight(maxHeightPx);
        }
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);

        SummarySheet sheet = new SummarySheet(activity, video, mode, seeker, dialog, content);
        sheet.bindChrome(content, onWatch);
        dialog.setOnDismissListener(d -> sheet.stop());
        sheet.start();
        return dialog;
    }

    private void bindChrome(View content, @Nullable Runnable onWatch) {
        content.findViewById(R.id.summary_close).setOnClickListener(v -> mDialog.dismiss());
        if (mMode != SummaryPrompt.MODE_SHORT) {
            return;
        }

        content.findViewById(R.id.summary_video).setVisibility(View.VISIBLE);
        ((TextView) content.findViewById(R.id.summary_video_title)).setText(mVideo.getTitle());
        String author = mVideo.getAuthor();
        String length = mVideo.badge;
        String subtitle = TextUtils.isEmpty(author) ? length
                : TextUtils.isEmpty(length) ? author : author + " · " + length;
        ((TextView) content.findViewById(R.id.summary_video_subtitle)).setText(subtitle);
        ImageView thumbnail = content.findViewById(R.id.summary_video_thumbnail);
        if (!TextUtils.isEmpty(mVideo.cardImageUrl)) {
            Glide.with(mActivity).load(mVideo.cardImageUrl).into(thumbnail);
        }

        content.findViewById(R.id.summary_actions).setVisibility(View.VISIBLE);
        content.findViewById(R.id.summary_dismiss).setOnClickListener(v -> mDialog.dismiss());
        View watch = content.findViewById(R.id.summary_watch);
        if (onWatch == null) {
            watch.setVisibility(View.GONE);
        } else {
            watch.setOnClickListener(v -> {
                mDialog.dismiss();
                onWatch.run();
            });
        }
    }

    private void start() {
        stop();
        showOnly(mLoading);
        mPulse = ObjectAnimator.ofFloat(mLoading, View.ALPHA, 1f, 0.45f);
        mPulse.setDuration(PULSE_MS);
        mPulse.setRepeatMode(ValueAnimator.REVERSE);
        mPulse.setRepeatCount(ValueAnimator.INFINITE);
        mPulse.start();
        mRequest = Summarizer.summarize(mActivity, mVideo, mMode, mMode == SummaryPrompt.MODE_SHORT,
                new Summarizer.Callback() {
                    @Override
                    public void onSummary(SummaryResult result) {
                        stopPulse();
                        show(result);
                    }

                    @Override
                    public void onError(SummaryException error) {
                        stopPulse();
                        showError(error);
                    }
                });
    }

    private void stop() {
        if (mRequest != null) {
            mRequest.dispose();
            mRequest = null;
        }
        stopPulse();
    }

    private void stopPulse() {
        if (mPulse != null) {
            mPulse.cancel();
            mPulse = null;
        }
        mLoading.setAlpha(1f);
    }

    /** Hides every state of the scroll area but {@code visible}. */
    private void showOnly(@Nullable View visible) {
        View[] states = {mLoading, mBody, mWorth, mPointsHeader, mPoints, mBottomHeader, mBottom, mError, mFooter};
        for (View view : states) {
            view.setVisibility(view == visible ? View.VISIBLE : View.GONE);
        }
    }

    private void show(SummaryResult result) {
        showOnly(null);
        Context context = mActivity;
        setText(mBody, result.summary);

        if (!TextUtils.isEmpty(result.worth)) {
            SpannableStringBuilder worth = new SpannableStringBuilder(context.getString(R.string.mobile_summary_worth));
            worth.setSpan(new StyleSpan(Typeface.BOLD), 0, worth.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            worth.append(' ').append(result.worth);
            setText(mWorth, worth);
        }

        boolean seekable = false;
        mPoints.removeAllViews();
        if (!result.points.isEmpty()) {
            LayoutInflater inflater = LayoutInflater.from(context);
            for (SummaryResult.Point point : result.points) {
                View row = inflater.inflate(R.layout.item_mobile_summary_point, mPoints, false);
                String time = Transcript.time(point.timeMs * 1000);
                ((TextView) row.findViewById(R.id.summary_point_time)).setText(time);
                ((TextView) row.findViewById(R.id.summary_point_text)).setText(point.text);
                if (mSeeker != null) {
                    seekable = true;
                    row.setContentDescription(context.getString(R.string.mobile_summary_point_description, time, point.text));
                    row.setOnClickListener(v -> mSeeker.seekTo(point.timeMs));
                } else {
                    row.setBackground(null);
                }
                mPoints.addView(row);
            }
            mPointsHeader.setVisibility(View.VISIBLE);
            mPoints.setVisibility(View.VISIBLE);
        }

        if (!TextUtils.isEmpty(result.bottomLine)) {
            mBottomHeader.setVisibility(View.VISIBLE);
            setText(mBottom, result.bottomLine);
        }

        setText(mFooter, context.getString(seekable ? R.string.mobile_summary_footer_full : R.string.mobile_summary_footer,
                result.madeBy));
        mScroll.scrollTo(0, 0);
    }

    private static void setText(TextView view, @Nullable CharSequence text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    private void showError(SummaryException error) {
        showOnly(mError);
        mErrorText.setText(message(mActivity, error));
        if (error.needsSettings()) {
            mErrorAction.setVisibility(View.VISIBLE);
            mErrorAction.setText(R.string.mobile_summary_open_settings);
            mErrorAction.setOnClickListener(v -> {
                mDialog.dismiss();
                mActivity.startActivity(MobileSettingsActivity.intent(mActivity, SettingsPages.AI_SUMMARY));
            });
        } else if (error.canRetry()) {
            mErrorAction.setVisibility(View.VISIBLE);
            mErrorAction.setText(R.string.mobile_summary_retry);
            mErrorAction.setOnClickListener(v -> start());
        } else {
            mErrorAction.setVisibility(View.GONE);
        }
    }

    /** What went wrong, in the words of the sheet (and of Settings' key check). */
    @NonNull
    public static String message(@NonNull Context context, @NonNull SummaryException error) {
        AiService service = SummaryPrefs.getService(context);
        String name = service != null ? Summarizer.serviceName(context, service) : "";
        switch (error.problem) {
            case NO_KEY:
                return context.getString(R.string.mobile_summary_error_no_key);
            case UNKNOWN_SERVICE:
                return context.getString(R.string.mobile_summary_error_unknown_service);
            case NEEDS_SETUP:
                return context.getString(R.string.mobile_summary_error_needs_setup);
            case BAD_KEY:
                return context.getString(R.string.mobile_summary_error_bad_key, name);
            case BAD_MODEL:
                return context.getString(R.string.mobile_summary_error_bad_model, name,
                        service != null ? SummaryPrefs.getModel(context, service) : "");
            case QUOTA:
                return context.getString(R.string.mobile_summary_error_quota, name);
            case NO_CAPTIONS:
                return context.getString(R.string.mobile_summary_error_no_captions);
            case NOT_AVAILABLE:
                return context.getString(R.string.mobile_summary_error_not_available);
            case NETWORK:
                return context.getString(R.string.mobile_summary_error_network);
            case DECLINED:
                return context.getString(R.string.mobile_summary_error_declined, name);
            case BAD_ANSWER:
                return context.getString(R.string.mobile_summary_error_bad_answer);
            case SERVICE:
            default:
                return !TextUtils.isEmpty(error.detail)
                        ? context.getString(R.string.mobile_summary_error_service_detail, name, error.detail)
                        : context.getString(R.string.mobile_summary_error_service, name);
        }
    }
}
