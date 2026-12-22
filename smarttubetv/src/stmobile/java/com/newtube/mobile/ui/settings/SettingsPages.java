package com.newtube.mobile.ui.settings;

import android.content.Context;

import androidx.annotation.NonNull;

import com.liskovsoft.appupdatechecker2.AppUpdateChecker;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.AppInfoHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AppUpdatePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.DiagnosticLog;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.DevLogExport;
import com.newtube.mobile.DevLogging;
import com.newtube.mobile.stats.LocalStats;
import com.newtube.mobile.stats.StatsCalendar;
import com.newtube.mobile.ui.about.AboutShareRows;
import com.newtube.mobile.ui.browse.AccountsSheet;
import com.newtube.mobile.ui.common.MobileSnackbar;
import com.newtube.mobile.ui.common.ThemeMode;
import com.newtube.mobile.update.TestBuilds;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * The phone Settings tree (issue #2), modelled on YouTube's: a top level of sections with icons,
 * each opening one short page. Pages are built on demand from the prefs classes; page ids are plain
 * strings so a recreated screen rebuilds the same pages.
 *
 * <pre>
 * Settings
 *   [ Search settings ]          (SettingsSearchFragment: every row of every page)
 *   Account                      (the accounts sheet)
 *   App:      Appearance (› Bottom bar, You tab, Video menu) · General · Hidden videos · History and privacy
 *   Player:   Playback · Player screen · Quality and sound · Captions
 *   Features: Downloads · SponsorBlock · DeArrow · Stats (StatsFragment)
 *   Other:    Backup and restore · Advanced · Developer · About
 * </pre>
 */
public final class SettingsPages {
    public static final String ROOT = "root";
    public static final String APPEARANCE = "appearance";
    public static final String GENERAL = "general";
    public static final String DOWNLOADS = "downloads";
    public static final String DOWNLOAD_QUALITY = "download_quality";
    public static final String DOWNLOAD_SUBTITLES = "download_subtitles";
    public static final String DOWNLOAD_SYNCED = "download_synced";
    public static final String FEEDS_TABS = "feeds_tabs";
    public static final String YOU_TAB = "you_tab";
    public static final String FEEDS_HIDDEN = "feeds_hidden";
    public static final String FEEDS_MENU = "feeds_menu";
    public static final String PRIVACY = "privacy";
    public static final String PRODUCTIVITY = "productivity";
    public static final String PRODUCTIVITY_TOPICS = "productivity_topics";
    public static final String PLAYBACK = "playback";
    public static final String PLAYER_SCREEN = "player_screen";
    public static final String QUALITY = "quality";
    public static final String CAPTIONS = "captions";
    public static final String GENERATED_SUBTITLES = "generated_subtitles";
    public static final String SPONSORBLOCK = "sponsorblock";
    public static final String SPONSORBLOCK_MARKS = "sponsorblock_marks";
    public static final String DEARROW = "dearrow";
    public static final String BACKUP = "backup";
    public static final String ADVANCED = "advanced";
    public static final String DEVELOPER = "developer";
    public static final String ABOUT = "about";
    public static final String TEST_BUILDS = "test_builds";

    /** A built page: its title and rows. */
    public static final class Page {
        final CharSequence title;
        final List<SettingsRow> rows;

        Page(CharSequence title, List<SettingsRow> rows) {
            this.title = title;
            this.rows = rows;
        }
    }

    private SettingsPages() {
    }

    @NonNull
    static Page build(@NonNull Context context, @NonNull String id) {
        switch (id) {
            case APPEARANCE:
                return AppPages.appearance(context);
            case GENERAL:
                return AppPages.general(context);
            case DOWNLOADS:
                return AppPages.downloads(context);
            case DOWNLOAD_QUALITY:
                return AppPages.downloadQuality(context);
            case DOWNLOAD_SUBTITLES:
                return AppPages.downloadSubtitles(context);
            case DOWNLOAD_SYNCED:
                return AppPages.downloadSynced(context);
            case FEEDS_TABS:
                return AppPages.tabs(context);
            case YOU_TAB:
                return AppPages.youTab(context);
            case FEEDS_HIDDEN:
                return AppPages.hidden(context);
            case FEEDS_MENU:
                return AppPages.videoMenu(context);
            case PRIVACY:
                return AppPages.privacy(context);
            case PRODUCTIVITY:
                return ProductivityPages.productivity(context);
            case PRODUCTIVITY_TOPICS:
                return ProductivityPages.topics(context);
            case PLAYBACK:
                return PlayerPages.playback(context);
            case PLAYER_SCREEN:
                return PlayerPages.playerScreen(context);
            case QUALITY:
                return PlayerPages.quality(context);
            case CAPTIONS:
                return PlayerPages.captions(context);
            case GENERATED_SUBTITLES:
                return PlayerPages.generatedSubtitles(context);
            case SPONSORBLOCK:
                return PlayerPages.sponsorBlock(context);
            case SPONSORBLOCK_MARKS:
                return PlayerPages.sponsorBlockMarks(context);
            case DEARROW:
                return PlayerPages.deArrow(context);
            case BACKUP:
                return AppPages.backup(context);
            case ADVANCED:
                return PlayerPages.advanced(context);
            case DEVELOPER:
                return developer(context);
            case ABOUT:
                return about(context);
            case TEST_BUILDS:
                return TestBuildPages.testBuilds(context);
            case ROOT:
            default:
                return root(context);
        }
    }

    private static Page root(Context context) {
        List<SettingsRow> rows = new ArrayList<>();

        Account account = MediaServiceManager.instance().getSelectedAccount();
        boolean signedIn = account != null && !account.isEmpty();
        rows.add(SettingsRow.action(R.drawable.ic_settings_account,
                signedIn && account.getName() != null ? account.getName() : context.getString(R.string.mobile_settings_account),
                () -> signedIn ? (account.getEmail() != null ? account.getEmail() : context.getString(R.string.mobile_settings_account_switch))
                        : context.getString(R.string.mobile_settings_account_signed_out),
                page -> AccountsSheet.show(page.requireActivity(), page::rebuild)));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_group_app)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_appearance, context.getString(R.string.mobile_settings_appearance),
                null, APPEARANCE).summary(() -> appearanceSummary(context)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_general, context.getString(R.string.mobile_settings_general),
                context.getString(R.string.mobile_settings_general_summary), GENERAL));
        rows.add(SettingsRow.page(R.drawable.ic_settings_hidden, context.getString(R.string.mobile_settings_hidden),
                null, FEEDS_HIDDEN).summary(() -> AppPages.hiddenSummary(context)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_privacy, context.getString(R.string.mobile_settings_privacy),
                context.getString(R.string.mobile_settings_privacy_summary), PRIVACY));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_group_video)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_playback, context.getString(R.string.mobile_settings_playback),
                context.getString(R.string.mobile_settings_playback_summary), PLAYBACK));
        rows.add(SettingsRow.page(R.drawable.ic_settings_player_screen, context.getString(R.string.mobile_settings_player_screen),
                context.getString(R.string.mobile_settings_player_screen_summary), PLAYER_SCREEN));
        rows.add(SettingsRow.page(R.drawable.ic_settings_quality, context.getString(R.string.mobile_settings_quality),
                null, QUALITY).summary(() -> PlayerPages.qualitySummary(context)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_captions, context.getString(R.string.mobile_settings_captions),
                context.getString(R.string.mobile_settings_captions_summary), CAPTIONS));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_group_features)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_downloads, context.getString(R.string.mobile_settings_downloads_header),
                null, DOWNLOADS).summary(() -> AppPages.downloadQualitySummary(context)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_sponsorblock, context.getString(R.string.content_block_provider),
                null, SPONSORBLOCK).summary(() -> PlayerPages.sponsorBlockSummary(context)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_dearrow, context.getString(R.string.dearrow_provider),
                null, DEARROW).summary(() -> PlayerPages.deArrowSummary(context)));
        rows.add(SettingsRow.action(R.drawable.ic_settings_stats, context.getString(R.string.mobile_settings_stats),
                () -> statsSummary(context), page -> {
                    if (page.getActivity() instanceof MobileSettingsActivity) {
                        ((MobileSettingsActivity) page.getActivity()).openStats(page);
                    }
                }));
        rows.add(SettingsRow.page(R.drawable.ic_settings_productivity, context.getString(R.string.mobile_productivity),
                context.getString(R.string.mobile_productivity_summary), PRODUCTIVITY)
                .summary(() -> ProductivityPages.summary(context)));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_group_other)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_backup, context.getString(R.string.mobile_settings_backup),
                context.getString(R.string.mobile_settings_backup_summary), BACKUP));
        rows.add(SettingsRow.page(R.drawable.ic_settings_advanced, context.getString(R.string.mobile_settings_advanced),
                context.getString(R.string.mobile_settings_advanced_summary), ADVANCED));
        SettingsRow developer = SettingsRow.page(R.drawable.ic_settings_developer,
                context.getString(R.string.mobile_settings_developer), null, DEVELOPER);
        rows.add(developer.summary(() -> DevLogging.isRecording()
                ? context.getString(R.string.mobile_settings_developer_recording, DevLogging.remainingText())
                : context.getString(R.string.mobile_settings_developer_summary)));
        rows.add(SettingsRow.page(R.drawable.ic_settings_about, context.getString(R.string.mobile_settings_about),
                versionLine(context), ABOUT));

        return new Page(context.getString(R.string.header_settings), rows);
    }

    /** "Dark theme, thumbnails, video menu". */
    private static CharSequence appearanceSummary(Context context) {
        int theme = ThemeMode.get();
        String themeLabel = context.getString(theme == ThemeMode.LIGHT ? R.string.mobile_settings_theme_light_short
                : theme == ThemeMode.DARK ? R.string.mobile_settings_theme_dark_short : R.string.mobile_settings_theme_system_short);
        return context.getString(R.string.mobile_settings_appearance_summary_value, themeLabel);
    }

    /** "3 h 12 min watched this week" while stats are kept; "Off" after a no. */
    private static CharSequence statsSummary(Context context) {
        switch (LocalStats.getConsent(context)) {
            case LocalStats.CONSENT_ON:
                long today = StatsCalendar.today();
                long week = StatsCalendar.weekStart(today, Calendar.getInstance().getFirstDayOfWeek());
                return context.getString(R.string.mobile_settings_stats_summary_on,
                        StatsFragment.duration(context, LocalStats.snapshot(context).sum(week, today).watchMs));
            case LocalStats.CONSENT_OFF:
                return context.getString(R.string.mobile_settings_stats_summary_off);
            default:
                return context.getString(R.string.mobile_settings_stats_summary);
        }
    }

    private static String versionLine(Context context) {
        if (TestBuilds.isTestBuild()) {
            return context.getString(R.string.app_name) + " " + AppInfoHelpers.getAppVersionName(context) + " · "
                    + context.getString(R.string.mobile_settings_test_build_of, TestBuilds.installedBranch());
        }
        return context.getString(R.string.app_name) + " " + AppInfoHelpers.getAppVersionName(context);
    }

    /** Logs for a bug report: record for five minutes, choose what, send or clear. */
    private static Page developer(Context context) {
        List<SettingsRow> rows = new ArrayList<>();
        rows.add(SettingsRow.note(context.getString(R.string.mobile_settings_developer_note)));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_developer_logging)));
        rows.add(SettingsRow.toggle(context.getString(R.string.mobile_settings_developer_record), null,
                DevLogging::isRecording, DevLogging::setRecording)
                .summary(() -> DevLogging.isRecording()
                        ? context.getString(R.string.mobile_settings_developer_record_on, DevLogging.remainingText())
                        : context.getString(R.string.mobile_settings_developer_record_off)));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_developer_what)));
        rows.add(developerKind(context, DevLogging.CARDS, R.string.mobile_settings_developer_cards,
                R.string.mobile_settings_developer_cards_summary));
        rows.add(developerKind(context, DevLogging.FEED, R.string.mobile_settings_developer_feed,
                R.string.mobile_settings_developer_feed_summary));
        rows.add(developerKind(context, DevLogging.NETWORK, R.string.mobile_settings_developer_network,
                R.string.mobile_settings_developer_network_summary));
        rows.add(developerKind(context, DevLogging.PLAYER, R.string.mobile_settings_developer_player,
                R.string.mobile_settings_developer_player_summary));

        rows.add(SettingsRow.divider());
        rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_developer_download),
                context.getString(R.string.mobile_settings_developer_download_summary),
                page -> DevLogExport.download(page.requireContext())));
        rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_developer_clear),
                context.getString(R.string.mobile_settings_developer_clear_summary),
                page -> {
                    DiagnosticLog.clear();
                    MobileSnackbar.show(page.requireContext(), R.string.mobile_settings_developer_cleared);
                }));

        return new Page(context.getString(R.string.mobile_settings_developer), rows);
    }

    private static SettingsRow developerKind(Context context, int kind, int title, int summary) {
        return SettingsRow.check(context.getString(title), context.getString(summary),
                () -> DevLogging.isChosen(kind), on -> DevLogging.setChosen(kind, on));
    }

    private static Page about(Context context) {
        List<SettingsRow> rows = new ArrayList<>();

        if (AppUpdatePresenter.isInAppUpdatesDisabled()) {
            // Store build (-Pfdroid): the version stays, the update row and switch go.
            rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_version), versionLine(context), page -> { }));
        } else {
            rows.add(SettingsRow.action(context.getString(R.string.check_for_updates), versionLine(context),
                    page -> AppUpdatePresenter.instance(page.requireContext()).start(true)));
            AppUpdateChecker checker = new AppUpdateChecker(context, null);
            rows.add(SettingsRow.toggle(context.getString(R.string.check_updates_auto),
                    context.getString(R.string.mobile_settings_update_notify_summary),
                    checker::isUpdateCheckEnabled, checker::setUpdateCheckEnabled));
        }

        rows.add(SettingsRow.page(context.getString(R.string.mobile_settings_test_builds),
                () -> context.getString(TestBuilds.isTestBuild() ? R.string.mobile_settings_test_builds_back_here
                        : R.string.mobile_settings_test_builds_summary), TEST_BUILDS));

        rows.add(SettingsRow.divider());
        rows.add(SettingsRow.action(context.getString(R.string.diagnostic_log_send),
                context.getString(R.string.diagnostic_log_send_desc),
                page -> DiagnosticLog.share(page.requireContext())));
        for (OptionItem item : AboutShareRows.create(context)) {
            rows.add(SettingsRow.action(item.getTitle(), item.getDescription(), page -> item.onSelect(true)));
        }
        rows.add(SettingsRow.action(context.getString(R.string.about_source_code),
                context.getString(R.string.about_source_code_url).replace("https://", ""),
                page -> Utils.openLinkExt(page.requireContext(), context.getString(R.string.about_source_code_url))));
        rows.add(SettingsRow.action(context.getString(R.string.about_license),
                context.getString(R.string.about_license_name),
                page -> Utils.openLinkExt(page.requireContext(), context.getString(R.string.about_license_url))));

        return new Page(context.getString(R.string.about_app, context.getString(R.string.app_name)), rows);
    }
}
