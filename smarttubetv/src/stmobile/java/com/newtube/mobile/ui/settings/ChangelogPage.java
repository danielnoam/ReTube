package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Typeface;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.tv.BuildConfig;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.update.Changelog;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;

/**
 * NEWTUBE(changelog): Settings > About > Changelog, the same page as Waypage's: every version,
 * newest first, "You have this" by the installed one, and on a build with changes that no release
 * has yet (a test build), those on top as "Not released yet". The files are bundled by
 * build.gradle's BundleChangelogTask, so the page needs no network.
 */
final class ChangelogPage {
    private static final String TAG = ChangelogPage.class.getSimpleName();
    private static final String FOLDER = "changelog/";
    private static final String BOLD = "**";

    /** The files can't change while the app runs: read once per language. */
    @Nullable private static List<Changelog.Version> sVersions;
    @Nullable private static String sLanguage;

    private ChangelogPage() {
    }

    static SettingsPages.Page build(Context context) {
        return build(context, load(context), BuildConfig.VERSION_NAME);
    }

    @VisibleForTesting
    static SettingsPages.Page build(Context context, @NonNull List<Changelog.Version> versions, @NonNull String installedName) {
        List<SettingsRow> rows = new ArrayList<>();
        if (versions.isEmpty()) {
            rows.add(SettingsRow.note(context.getString(R.string.mobile_settings_changelog_failed)));
        }
        Changelog.Version installed = Changelog.installed(versions, installedName);
        for (Changelog.Version version : versions) {
            if (!rows.isEmpty()) {
                rows.add(SettingsRow.divider());
            }
            rows.add(SettingsRow.changelog(SettingsRow.KIND_CHANGELOG_VERSION, heading(context, version, version == installed)));
            for (Changelog.Section section : version.sections) {
                rows.add(SettingsRow.changelog(SettingsRow.KIND_CHANGELOG_SECTION, section.title));
                for (String item : section.items) {
                    rows.add(SettingsRow.changelog(SettingsRow.KIND_CHANGELOG_ITEM, bullet(context, item)));
                }
            }
        }
        return new SettingsPages.Page(context.getString(R.string.mobile_settings_changelog), rows);
    }

    private static synchronized List<Changelog.Version> load(Context context) {
        String language = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        if (sVersions == null || !language.equals(sLanguage)) {
            sVersions = read(context.getAssets(), language);
            sLanguage = language;
        }
        return sVersions;
    }

    private static List<Changelog.Version> read(AssetManager assets, String language) {
        List<Changelog.Version> versions = new ArrayList<>();
        try {
            try (Reader reader = open(assets, "CHANGELOG.md")) {
                versions.addAll(Changelog.parse(reader));
            }
            if ("es".equals(language)) {
                try (Reader reader = open(assets, "CHANGELOG.es.md")) {
                    versions = Changelog.translate(versions, Changelog.parse(reader));
                }
            }
            try (Reader reader = open(assets, "UNRELEASED.md")) {
                Changelog.Version unreleased = Changelog.parseUnreleased(reader);
                if (unreleased != null) {
                    versions.add(0, unreleased);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Couldn't read the changelog: %s", e);
        }
        return versions;
    }

    private static Reader open(AssetManager assets, String name) throws IOException {
        return new InputStreamReader(assets.open(FOLDER + name), StandardCharsets.UTF_8);
    }

    /** "1.20.0  You have this" with the date under it. */
    private static CharSequence heading(Context context, Changelog.Version version, boolean installed) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        append(text, version.name != null ? version.name : context.getString(R.string.mobile_settings_changelog_unreleased),
                new StyleSpan(Typeface.BOLD));
        if (installed) {
            text.append("   ");
            append(text, context.getString(R.string.mobile_settings_changelog_installed), new RelativeSizeSpan(0.6f),
                    new ForegroundColorSpan(ContextCompat.getColor(context, R.color.mobile_color_link)));
        }
        if (version.date != null) {
            text.append("\n\u200E"); // left-to-right mark: an Arabic date stays under its version, not across from it
            Locale locale = context.getResources().getConfiguration().getLocales().get(0);
            append(text, DateFormat.getDateInstance(DateFormat.LONG, locale).format(
                            new GregorianCalendar(version.date[0], version.date[1] - 1, version.date[2]).getTime()),
                    new RelativeSizeSpan(0.6f),
                    new ForegroundColorSpan(ContextCompat.getColor(context, R.color.mobile_color_on_surface_secondary)));
        }
        return text;
    }

    /** An item as a bullet whose wrapped lines hang under its text; **marked** words are bold. */
    @VisibleForTesting
    static CharSequence bullet(Context context, String item) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        int at = 0;
        while (at < item.length()) {
            int open = item.indexOf(BOLD, at);
            int close = open >= 0 ? item.indexOf(BOLD, open + BOLD.length()) : -1;
            if (close < 0) {
                text.append(item, at, item.length());
                break;
            }
            text.append(item, at, open);
            append(text, item.substring(open + BOLD.length(), close), new StyleSpan(Typeface.BOLD),
                    new ForegroundColorSpan(ContextCompat.getColor(context, R.color.mobile_color_on_surface)));
            at = close + BOLD.length();
        }
        int color = ContextCompat.getColor(context, R.color.mobile_color_on_surface_secondary);
        text.setSpan(Build.VERSION.SDK_INT >= 28 ? new BulletSpan(dp(context, 10), color, dp(context, 2))
                : new BulletSpan(dp(context, 10), color), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static void append(SpannableStringBuilder text, String part, Object... spans) {
        int start = text.length();
        text.append(part);
        for (Object span : spans) {
            text.setSpan(span, start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
