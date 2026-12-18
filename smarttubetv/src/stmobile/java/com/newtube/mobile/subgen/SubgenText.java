package com.newtube.mobile.subgen;

import android.content.Context;
import android.text.format.Formatter;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.downloads.DownloadSubtitles;

/** User-facing wording for jobs, sizes and languages. */
public final class SubgenText {
    private SubgenText() {
    }

    /** "Downloading the Hebrew model · 42%", "Transcribing · 63% · about 4 min left". */
    public static String phase(Context context, SubgenJobs.Job job) {
        String percent = job.progress >= 0 ? Math.round(job.progress * 100) + "%" : null;
        String text;
        switch (job.phase) {
            case DOWNLOADING:
                text = context.getString(R.string.subgen_phase_downloading, language(job.model.language));
                break;
            case FETCHING_AUDIO:
                text = context.getString(R.string.subgen_phase_audio);
                break;
            case TRANSCRIBING:
                text = context.getString(R.string.subgen_phase_transcribing);
                break;
            case DONE:
                return context.getString(R.string.subgen_phase_done);
            case FAILED:
                return job.error != null ? job.error : context.getString(R.string.subgen_error_generic);
            case CANCELLED:
                return context.getString(R.string.subgen_phase_cancelled);
            case QUEUED:
            default:
                return context.getString(R.string.subgen_phase_starting);
        }
        if (percent != null) {
            text += " · " + percent;
        }
        if (job.phase == SubgenJobs.Phase.TRANSCRIBING && job.remainingMs > 0) {
            text += " · " + context.getString(R.string.subgen_time_left, duration(context, job.remainingMs / 1000));
        }
        return text;
    }

    /** Localized language name: "English", "Hebrew" / "עברית" in the phone's language. */
    public static String language(String code) {
        return DownloadSubtitles.languageName(code);
    }

    public static String size(Context context, long bytes) {
        return Formatter.formatShortFileSize(context, bytes);
    }

    /** "about 4 min", "about 1 h 10 min", "under a minute". */
    public static String duration(Context context, long seconds) {
        if (seconds < 60) {
            return context.getString(R.string.subgen_duration_under_minute);
        }
        long minutes = (seconds + 59) / 60;
        if (minutes < 60) {
            return context.getString(R.string.subgen_duration_minutes, minutes);
        }
        return context.getString(R.string.subgen_duration_hours, minutes / 60, minutes % 60);
    }
}
