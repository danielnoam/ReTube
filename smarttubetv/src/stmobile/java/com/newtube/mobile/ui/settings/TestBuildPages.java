package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.common.MobileSnackbar;
import com.newtube.mobile.update.TestBuilds;

import java.util.ArrayList;
import java.util.List;

/** Settings > About > Test builds: the branches CI built for labelled pull requests (see TestBuilds). */
final class TestBuildPages {
    private TestBuildPages() {
    }

    /** Opens a build's details. */
    interface Details {
        void open(TestBuilds.Build build);
    }

    /** The page as the search index reads it. */
    static SettingsPages.Page testBuilds(Context context) {
        return testBuilds(context, build -> { });
    }

    static SettingsPages.Page testBuilds(Context context, Details details) {
        TestBuilds.restoreDownload(context);
        List<SettingsRow> rows = new ArrayList<>();
        rows.add(SettingsRow.note(context.getString(R.string.mobile_settings_test_builds_note)));

        // The builds already listed stay on screen while GitHub is asked again, or can't be reached.
        boolean asking = TestBuilds.loadState() == TestBuilds.Load.LOADING || TestBuilds.loadState() == TestBuilds.Load.IDLE;
        if (asking && TestBuilds.builds().isEmpty()) {
            rows.add(SettingsRow.note(context.getString(R.string.mobile_settings_test_builds_loading)));
        } else if (TestBuilds.loadState() == TestBuilds.Load.FAILED) {
            rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_test_builds_failed),
                    context.getString(R.string.mobile_settings_test_builds_retry), page -> TestBuilds.load()));
        } else if (TestBuilds.builds().isEmpty()) {
            rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_test_builds_none),
                    context.getString(R.string.mobile_settings_test_builds_none_summary), page -> TestBuilds.load()));
        }
        for (TestBuilds.Build build : TestBuilds.builds()) {
            SettingsRow row = SettingsRow.action(build.title, rowSummary(context, build, false), page -> tap(page, build));
            addCancel(context, row, build);
            row.endButton(R.drawable.ic_mobile_test_build_details, context.getString(R.string.mobile_settings_test_build_details),
                    arrow -> details.open(build));
            rows.add(row);
        }

        TestBuilds.Build stable = TestBuilds.stable();
        if (TestBuilds.isTestBuild() && stable != null) {
            rows.add(SettingsRow.divider());
            // Android takes an equal versionCode over the app, not a lower one: a branch that raised the
            // version number can't go back without an uninstall.
            boolean stuck = installedCode(context) > stable.versionCode;
            SettingsRow back = SettingsRow.action(context.getString(R.string.mobile_settings_test_build_back),
                    stuck ? context.getString(R.string.mobile_settings_test_build_uninstall_first, stable.versionName)
                            : rowSummary(context, stable, true),
                    page -> {
                        if (!stuck) {
                            tap(page, stable);
                        }
                    });
            addCancel(context, back, stable);
            rows.add(back);
        }
        return new SettingsPages.Page(context.getString(R.string.mobile_settings_test_builds), rows);
    }

    private static void addCancel(Context context, SettingsRow row, TestBuilds.Build build) {
        if (TestBuilds.dlStateOf(build) == TestBuilds.Dl.DOWNLOADING) {
            row.endButton(R.drawable.ic_sheet_close, context.getString(R.string.mobile_settings_test_build_cancel),
                    button -> TestBuilds.cancelDownload());
        }
    }

    /** What it is (PR, branch, commit, or the version), when it was built, and what a tap does: a line each. */
    static CharSequence rowSummary(Context context, TestBuilds.Build build, boolean release) {
        if (build.apkUrl == null) {
            return context.getString(R.string.mobile_settings_test_build_no_apk);
        }
        String meta = release ? build.versionName
                : context.getString(R.string.mobile_settings_test_build_meta, build.pr, build.branch, build.shortCommit());
        String built = build.createdAt > 0
                ? context.getString(R.string.mobile_settings_test_build_built, DateUtils.formatDateTime(context, build.createdAt,
                        DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH))
                : null;
        return TextUtils.concat(meta + "\n" + (built != null ? built + "\n" : ""), action(context, build, release));
    }

    /** The button of a build's sheet, in the state its download is in. */
    static final class SheetAction {
        final String text;
        final boolean enabled;
        /** 0: none. */
        @DrawableRes final int icon;

        private SheetAction(String text, boolean enabled, @DrawableRes int icon) {
            this.text = text;
            this.enabled = enabled;
            this.icon = icon;
        }
    }

    /** Null when the build has no APK for this phone. */
    @Nullable
    static SheetAction sheetAction(Context context, TestBuilds.Build build) {
        if (build.apkUrl == null) {
            return null;
        }
        TestBuilds.Dl state = TestBuilds.dlStateOf(build);
        if (state == TestBuilds.Dl.DOWNLOADING) {
            return new SheetAction(context.getString(R.string.mobile_settings_test_build_sheet_cancel,
                    TestBuilds.percent(TestBuilds.dlBytes(), TestBuilds.dlTotal())), true, R.drawable.ic_sheet_close);
        }
        if (isInstalled(build)) {
            return new SheetAction(context.getString(R.string.mobile_settings_test_build_installed), false, R.drawable.ic_mobile_check);
        }
        if (TestBuilds.dlState() == TestBuilds.Dl.DOWNLOADING) {
            return new SheetAction(context.getString(R.string.mobile_settings_test_build_busy), false, 0);
        }
        if (state == TestBuilds.Dl.READY) {
            return new SheetAction(context.getString(R.string.mobile_settings_test_build_sheet_install), true, 0);
        }
        if (state == TestBuilds.Dl.FAILED) {
            return new SheetAction(context.getString(R.string.mobile_settings_test_build_sheet_retry), true, R.drawable.ic_menu_download);
        }
        return new SheetAction(build.apkSize > 0
                ? context.getString(R.string.mobile_settings_test_build_sheet_download_size, Formatter.formatShortFileSize(context, build.apkSize))
                : context.getString(R.string.mobile_settings_test_build_sheet_download), true, R.drawable.ic_menu_download);
    }

    private static boolean isInstalled(TestBuilds.Build build) {
        return TestBuilds.isTestBuild() && !build.commit.isEmpty() && build.commit.startsWith(TestBuilds.installedCommit());
    }

    private static CharSequence action(Context context, TestBuilds.Build build, boolean release) {
        TestBuilds.Dl state = TestBuilds.dlStateOf(build);
        if (state == TestBuilds.Dl.DOWNLOADING) {
            return colored(context, TestBuilds.downloadingText(context), R.color.mobile_settings_test_build_downloading);
        }
        if (!release && isInstalled(build)) {
            return colored(context, context.getString(R.string.mobile_settings_test_build_installed), R.color.mobile_settings_test_build_ready);
        }
        if (state == TestBuilds.Dl.READY) {
            return colored(context, context.getString(R.string.mobile_settings_test_build_ready), R.color.mobile_settings_test_build_ready);
        }
        if (state == TestBuilds.Dl.FAILED) {
            return colored(context, context.getString(R.string.mobile_settings_test_build_failed), R.color.mobile_settings_test_build_failed);
        }
        return build.apkSize > 0
                ? context.getString(R.string.mobile_settings_test_build_download_size, Formatter.formatShortFileSize(context, build.apkSize))
                : context.getString(R.string.mobile_settings_test_build_download);
    }

    /** A build's state has its own colour, so it stands out in the list. */
    private static CharSequence colored(Context context, String text, @ColorRes int color) {
        SpannableString colored = new SpannableString(text);
        colored.setSpan(new ForegroundColorSpan(ContextCompat.getColor(context, color)),
                0, colored.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return colored;
    }

    static void tap(SettingsPageFragment page, TestBuilds.Build build) {
        if (build.apkUrl == null) {
            return;
        }
        TestBuilds.Dl state = TestBuilds.dlStateOf(build);
        if (state == TestBuilds.Dl.READY) {
            install(page.requireActivity());
        } else if (TestBuilds.dlState() != TestBuilds.Dl.DOWNLOADING) {
            TestBuilds.download(page.requireContext(), build);
        } else if (state != TestBuilds.Dl.DOWNLOADING) {
            MobileSnackbar.show(page.requireContext(), R.string.mobile_settings_test_build_busy);
        }
    }

    /** Hands the downloaded build to Android's installer, or says what is in the way. */
    static void install(Activity activity) {
        TestBuilds.restoreDownload(activity);
        if (TestBuilds.dlState() != TestBuilds.Dl.READY) {
            return;
        }
        if (!TestBuilds.canInstallPackages(activity)) {
            MobileSnackbar.show(activity, R.string.mobile_settings_test_build_permission);
            TestBuilds.openInstallPermission(activity);
        } else if (!TestBuilds.install(activity)) {
            MobileSnackbar.show(activity, R.string.mobile_settings_test_build_no_installer);
        }
    }

    private static int installedCode(Context context) {
        try {
            return (int) androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
                    context.getPackageManager().getPackageInfo(context.getPackageName(), 0));
        } catch (Exception e) {
            return 0;
        }
    }
}
