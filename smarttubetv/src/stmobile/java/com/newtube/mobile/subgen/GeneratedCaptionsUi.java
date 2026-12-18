package com.newtube.mobile.subgen;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.view.View;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.smartyoutubetv2.tv.BuildConfig;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.downloads.TranscriptionAudio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The player's side of generated subtitles: the rows they add to the captions sheet and the
 * "Generate subtitles" dialog. {@code MobilePlaybackActivity} only calls in here.
 */
public final class GeneratedCaptionsUi {
    /** Whether this build has the feature at all (the F-Droid build doesn't). */
    public static boolean isEnabled() {
        return BuildConfig.SUBTITLE_GEN && SttStorage.isEngineSupported();
    }

    /** How the sheet adds a row (the activity's own row style). */
    public interface Rows {
        void add(String label, boolean checked, Runnable onClick);
    }

    /** What the activity does when a generated track is picked. */
    public interface Picker {
        void showGenerated(String language);
    }

    private GeneratedCaptionsUi() {
    }

    /**
     * Adds the video's generated tracks (saved, or being made), and "Generate subtitles…" when
     * {@link SubgenOffer} says so.
     *
     * @return whether any generated track (saved or in progress) exists for the video
     */
    public static boolean addSheetRows(Activity activity, Rows rows, @Nullable String videoId,
                                       @Nullable String title, @Nullable MediaItemFormatInfo info,
                                       GeneratedCaptionsOverlay overlay, Picker picker, Runnable dismiss) {
        if (!isEnabled() || videoId == null) {
            return false;
        }
        boolean any = false;
        SubgenJobs.Job job = SubgenJobs.forVideo(videoId);
        String jobLanguage = job != null && job.isActive() ? job.model.language : null;

        for (String language : SubgenJobs.savedLanguages(activity, videoId)) {
            if (language.equals(jobLanguage)) {
                continue; // the running job's row stands for it
            }
            any = true;
            String name = SubgenText.language(language);
            String label = SubgenJobs.isPartial(activity, videoId, language)
                    ? activity.getString(R.string.subgen_track_partial, name)
                    : activity.getString(R.string.subgen_track_label, name);
            rows.add(label, overlay.isShowing(videoId, language), () -> {
                picker.showGenerated(language);
                dismiss.run();
            });
        }

        if (jobLanguage != null) {
            any = true;
            String percent = job.progress >= 0 ? Math.round(job.progress * 100) + "%" : "";
            rows.add(activity.getString(R.string.subgen_track_generating, SubgenText.language(jobLanguage), percent),
                    overlay.isShowing(videoId, jobLanguage), () -> {
                        picker.showGenerated(jobLanguage);
                        dismiss.run();
                    });
        }

        String spoken = spokenLanguage(info, title);
        boolean live = info != null && info.isLive();
        if (jobLanguage == null && SubgenOffer.shouldOffer(true, spoken, captionLanguages(info), live)) {
            rows.add(activity.getString(R.string.subgen_generate_row), false, () -> {
                dismiss.run();
                showGenerateDialog(activity, videoId, title, info, spoken, picker);
            });
        }
        return any;
    }

    /** Label for the gear menu's Subtitles row while a generated track shows. */
    public static String currentLabel(Context context, String language) {
        return context.getString(R.string.subgen_track_label, SubgenText.language(language));
    }

    // ---------------------------------------------------------------------------------------------
    // Dialog
    // ---------------------------------------------------------------------------------------------

    static void showGenerateDialog(Activity activity, String videoId, @Nullable String title,
                                   @Nullable MediaItemFormatInfo info, @Nullable String spoken, Picker picker) {
        if (SubgenJobs.isBusy()) {
            new MaterialAlertDialogBuilder(activity, R.style.MobileAlertDialog)
                    .setTitle(R.string.subgen_dialog_title)
                    .setMessage(R.string.subgen_busy)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        long videoSeconds = parseSeconds(info != null ? info.getLengthSeconds() : null);
        String start = SubgenOffer.defaultLanguage(spoken, Locale.getDefault().getLanguage());

        View content = activity.getLayoutInflater().inflate(R.layout.dialog_subgen, null);
        RadioGroup group = content.findViewById(R.id.subgen_languages);
        TextView details = content.findViewById(R.id.subgen_details);
        List<SttCatalog.Model> models = new ArrayList<>(SttCatalog.MODELS);
        for (int i = 0; i < models.size(); i++) {
            SttCatalog.Model model = models.get(i);
            RadioButton button = new RadioButton(activity);
            button.setId(View.generateViewId());
            button.setTag(model);
            button.setText(SubgenText.language(model.language));
            button.setMinHeight(activity.getResources().getDimensionPixelSize(R.dimen.subgen_row_min_height));
            group.addView(button, new RadioGroup.LayoutParams(
                    RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT));
            if (model.language.equals(start)) {
                button.setChecked(true);
            }
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity, R.style.MobileAlertDialog)
                .setTitle(R.string.subgen_dialog_title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.subgen_dialog_start, null)
                .create();

        Runnable refresh = () -> {
            SttCatalog.Model model = checked(group);
            if (model == null) {
                return;
            }
            long missing = SttStorage.missingBytes(activity, model);
            boolean blocked = missing > 0 && SubgenPrefs.isWifiOnly(activity) && isMetered(activity);
            details.setText(detailsText(activity, model, missing, videoSeconds, blocked));
            if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!blocked);
            }
        };
        group.setOnCheckedChangeListener((g, id) -> refresh.run());
        dialog.setOnShowListener(d -> {
            refresh.run();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                SttCatalog.Model model = checked(group);
                if (model == null) {
                    return;
                }
                if (SubgenJobs.start(activity, videoId, title, model)) {
                    picker.showGenerated(model.language);
                }
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private static CharSequence detailsText(Context context, SttCatalog.Model model, long missingBytes,
                                            long videoSeconds, boolean blocked) {
        StringBuilder sb = new StringBuilder();
        if (missingBytes > 0) {
            boolean engineMissing = !SttStorage.isEngineInstalled(context);
            sb.append(context.getString(engineMissing ? R.string.subgen_dialog_download_engine
                            : R.string.subgen_dialog_download_model,
                    SubgenText.language(model.language), SubgenText.size(context, missingBytes)));
        } else {
            sb.append(context.getString(R.string.subgen_dialog_ready));
        }
        if (videoSeconds > 0) {
            long estimate = SubgenOffer.estimateSeconds(videoSeconds, model, missingBytes);
            sb.append("\n\n").append(context.getString(R.string.subgen_dialog_estimate,
                    SubgenText.duration(context, estimate)));
        }
        sb.append("\n\n").append(context.getString(R.string.subgen_dialog_privacy));
        if (blocked) {
            sb.append("\n\n").append(context.getString(R.string.subgen_dialog_wifi_blocked));
        }
        return sb;
    }

    @Nullable
    private static SttCatalog.Model checked(RadioGroup group) {
        View view = group.findViewById(group.getCheckedRadioButtonId());
        return view != null ? (SttCatalog.Model) view.getTag() : null;
    }

    // ---------------------------------------------------------------------------------------------

    @Nullable
    static String spokenLanguage(@Nullable MediaItemFormatInfo info, @Nullable String title) {
        return SubgenOffer.spokenLanguage(TranscriptionAudio.spokenLanguage(info),
                title != null ? title : info != null ? info.getTitle() : null);
    }

    /** The video's own caption languages: creator and speech-recognition tracks, no translations. */
    static List<String> captionLanguages(@Nullable MediaItemFormatInfo info) {
        List<String> result = new ArrayList<>();
        List<MediaSubtitle> subtitles = info != null ? info.getSubtitles() : null;
        if (subtitles == null) {
            return result;
        }
        for (MediaSubtitle subtitle : subtitles) {
            String url = subtitle.getBaseUrl();
            if (url != null && url.contains("tlang=")) {
                continue;
            }
            if (subtitle.getLanguageCode() != null) {
                result.add(subtitle.getLanguageCode());
            }
        }
        return result;
    }

    private static boolean isMetered(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm == null || cm.isActiveNetworkMetered();
    }

    static long parseSeconds(@Nullable String value) {
        if (value == null) {
            return -1;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
