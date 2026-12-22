package com.newtube.mobile.downloads;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.subgen.GeneratedCaptionsUi;
import com.newtube.mobile.subgen.SttCatalog;
import com.newtube.mobile.subgen.SttStorage;
import com.newtube.mobile.subgen.SubgenOffer;
import com.newtube.mobile.subgen.SubgenText;
import com.newtube.mobile.ui.browse.MobileBrowseActivity;
import com.newtube.mobile.ui.common.MetaSeparator;
import com.newtube.mobile.ui.common.MobileSnackbar;
import com.newtube.mobile.ui.settings.MobileSettingsActivity;
import com.newtube.mobile.ui.settings.SettingsPages;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * "Download" tapped: resolve the formats (the same single-flight /player fetch the player uses,
 * so from the watch page it is instant), then offer the rungs as one app dialog - the same
 * bottom sheet every other picker in the app is - and hand the choice to the service. With a
 * default quality list set (Settings > General > Downloads), the first quality of it the video
 * offers starts at once instead, and only {@code choose} (a long press) opens the sheet.
 */
public final class DownloadPicker {
    private static final long SLOW_FETCH_NOTICE_MS = 700;
    /** A little over the action Snackbar's 4 s on screen. */
    private static final long REWORD_WINDOW_MS = 6_000;

    @Nullable private static Disposable sFetch;

    private DownloadPicker() {
    }

    public static void show(Context context, Video video) {
        show(context, video, false);
    }

    /** {@code choose}: always open the sheet, even when a default quality is set. */
    public static void show(Context context, Video video, boolean choose) {
        if (context == null || video == null || video.videoId == null) {
            return;
        }
        if (video.isLive || video.isUpcoming) {
            MobileSnackbar.show(context, R.string.mobile_download_unavailable_live);
            return;
        }

        RxHelper.disposeActions(sFetch);

        Handler main = new Handler(Looper.getMainLooper());
        Runnable slowNotice = () -> MobileSnackbar.show(context, R.string.mobile_download_preparing);
        main.postDelayed(slowNotice, SLOW_FETCH_NOTICE_MS);

        sFetch = resolve(context, video, (choice, reason) -> {
            main.removeCallbacks(slowNotice);
            if (choice == null) {
                MobileSnackbar.show(context, reason != null ? reason : context.getString(R.string.mobile_download_unavailable), null, null);
                return;
            }
            int quality = DownloadPrefs.getDefaultQuality(context);
            DownloadOption instant = choose || !DownloadPrefs.isInstantDownload(context) ? null
                    : DownloadOptions.pickAtOrBelow(choice.options, quality);
            if (instant != null) {
                withGenerateConsent(context, choice, instant, () -> startInstant(context, video, choice, instant, quality));
            } else {
                present(context, choice, quality);
            }
        });
    }

    /**
     * Download, tapped with "Download instantly" on: the default quality (or the next one down)
     * starts at once. The message names the quality that started, says when the default wasn't
     * there, and Change takes the download back and opens the sheet.
     */
    private static void startInstant(Context context, Video video, Choice choice, DownloadOption option, int quality) {
        if (choice.alreadyHere(option)) {
            MobileSnackbar.show(context, context.getString(R.string.mobile_download_already_here),
                    context.getString(R.string.mobile_download_change), () -> show(context, video, true));
            return;
        }
        DownloadItem item = choice.enqueue(option);
        String label = choice.label(option);
        String size = DownloadOptions.formatBytes(option.totalBytes);
        String what = size.isEmpty() ? label : label + MetaSeparator.DOT + size;
        String started = DownloadOptions.isFallback(option, quality)
                ? context.getString(R.string.mobile_download_started_fallback, what, PlaylistDownload.qualityLabel(context, quality))
                : context.getString(R.string.mobile_download_started_size, what);
        MobileSnackbar.show(context, started, context.getString(R.string.mobile_download_change), () -> {
            MobileDownloadService.cancel(context, item);
            show(context, video, true);
        });
        rewordWhenDone(context, item, started, what);
    }

    /**
     * When this download will need subtitles made on the phone and the speech model isn't there
     * yet, say what it downloads (once) before starting; "without" starts the download alone.
     * Otherwise starts at once.
     */
    private static void withGenerateConsent(Context context, Choice choice, DownloadOption option, Runnable proceed) {
        String language = choice.generateLanguage(option);
        if (language == null) {
            proceed.run();
            return;
        }
        SttCatalog.Model model = SttCatalog.forLanguage(language);
        long missing = model != null ? SttStorage.missingBytes(context, model) : 0;
        if (missing <= 0) {
            proceed.run();
            return;
        }
        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_generate_yes),
                context.getString(R.string.mobile_download_generate_yes_desc,
                        SubgenText.language(language), SubgenText.size(context, missing)),
                item -> {
                    dialog.closeDialog();
                    choice.generateAgreed = true;
                    proceed.run();
                }));
        dialog.appendSingleButton(UiOptionItem.from(context.getString(R.string.mobile_download_generate_no),
                item -> {
                    dialog.closeDialog();
                    choice.skipGenerate = true;
                    proceed.run();
                }));
        dialog.showDialog(context.getString(R.string.mobile_download_generate_title));
    }

    /** Settings > Downloads, from the playlist sheet's Default quality row. */
    static void openDownloadSettings(Context context) {
        Intent intent = MobileSettingsActivity.intent(context, SettingsPages.DOWNLOADS);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    /** The picker's rows for a video, or null (with a reason when there is one) when it can't be downloaded. */
    interface ChoiceCallback {
        void onChoice(@Nullable Choice choice, @Nullable String reason);
    }

    static Disposable resolve(Context context, Video video, ChoiceCallback callback) {
        return YouTubeMediaItemService.instance()
                .getFormatInfoObserve(video.videoId)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(info -> {
                    if (info == null || info.isUnplayable()) {
                        callback.onChoice(null, info != null ? info.getPlayabilityReason() : null);
                        return;
                    }
                    // MediaMuxer's WebM writer takes Opus from Android 10.
                    List<DownloadOption> options = DownloadOptions.build(info.getAdaptiveFormats(), info.getUrlFormats(),
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
                    callback.onChoice(options.isEmpty() ? null : new Choice(context, video, info, options), null);
                }, error -> callback.onChoice(null, null));
    }

    private static void present(Context context, Choice choice, int quality) {
        AppDialogPresenter dialog = AppDialogPresenter.instance(context);

        DownloadOption suggested = DownloadOptions.pickAtOrBelow(choice.options, quality);
        for (DownloadOption option : choice.options) {
            String description = choice.description(option);
            if (option == suggested) {
                description += MetaSeparator.DOT + context.getString(R.string.mobile_download_default);
            }
            dialog.appendSingleButton(UiOptionItem.from(choice.label(option), description, optionItem -> {
                dialog.closeDialog();
                withGenerateConsent(context, choice, option, () -> start(context, choice, option));
            }));
        }

        appendSubtitles(context, dialog, choice);

        dialog.showDialog(context.getString(R.string.dialog_download));
    }

    /**
     * The sheet's Subtitles choice for this one download, preset from Settings > Downloads >
     * Subtitles: Off, the settings' pick when the video has it, and every track the video carries
     * (the creator's, then the auto-generated one). Audio-only downloads ignore it.
     */
    private static void appendSubtitles(Context context, AppDialogPresenter dialog, Choice choice) {
        List<SubtitleTrack> offered = new ArrayList<>();
        for (SubtitleTrack track : choice.tracks) {
            if (track.kind != SubtitleTrack.KIND_TRANSLATED) {
                offered.add(track);
            }
        }
        if (offered.isEmpty()) {
            return;
        }
        String preset = choice.subtitleSpec;
        List<SubtitleTrack> presetTracks = SubtitlePicker.pick(choice.tracks, preset);
        List<OptionItem> items = new ArrayList<>();
        items.add(UiOptionItem.from(context.getString(R.string.mobile_download_subtitles_off),
                option -> choice.subtitleSpec = null, presetTracks.isEmpty()));
        boolean presetListed = presetTracks.size() == 1 && offered.contains(presetTracks.get(0));
        if (!presetTracks.isEmpty() && !presetListed) {
            // "Every language" or a translation: one row for the whole preset.
            StringBuilder label = new StringBuilder();
            for (SubtitleTrack track : presetTracks) {
                if (label.length() > 0) {
                    label.append(", ");
                }
                label.append(DownloadSubtitles.label(context, track));
            }
            items.add(UiOptionItem.from(label, option -> choice.subtitleSpec = preset, true));
        }
        for (SubtitleTrack track : offered) {
            String spec = SubtitlePicker.track(track);
            items.add(UiOptionItem.from(DownloadSubtitles.label(context, track),
                    option -> choice.subtitleSpec = spec, presetListed && presetTracks.get(0) == track));
        }
        dialog.appendRadioCategory(context.getString(R.string.mobile_download_subtitles), items);
    }

    private static void start(Context context, Choice choice, DownloadOption option) {
        if (choice.alreadyHere(option)) {
            // NEWTUBE(snackbar): the same file is already on the device - say so rather
            // than queue a second copy under a "Download started".
            MobileSnackbar.show(context, context.getString(R.string.mobile_download_already_here),
                    context.getString(R.string.mobile_download_view), () -> openDownloads(context));
            return;
        }
        DownloadItem item = choice.enqueue(option);
        // NEWTUBE(snackbar): confirm with the quality and size, and a way to the Downloads tab.
        String size = DownloadOptions.formatBytes(option.totalBytes);
        String what = size.isEmpty() ? choice.label(option) : choice.label(option) + MetaSeparator.DOT + size;
        String started = context.getString(R.string.mobile_download_started_size, what);
        MobileSnackbar.show(context, started,
                context.getString(R.string.mobile_download_view), () -> openDownloads(context));
        rewordWhenDone(context, item, started, what);
    }

    /**
     * The rows of one picker and what picking a row does, shared by the in-app sheet and the
     * share-sheet screen ({@link ShareDownloadActivity}).
     */
    static final class Choice {
        private final Context mContext;
        private final String mVideoId;
        private final String mTitle;
        @Nullable private final String mAuthor;
        private final String mThumb;
        final List<DownloadOption> options;
        /** The video's caption tracks, and the ones a video download saves (settings, or the sheet). */
        final List<SubtitleTrack> tracks;
        @Nullable String subtitleSpec;
        /** The user started this one without the generated subtitles the settings ask for. */
        boolean skipGenerate;
        /** The user agreed to the speech model's one-time download for this one. */
        boolean generateAgreed;
        @Nullable private final String mSpokenLanguage;

        Choice(Context context, Video video, MediaItemFormatInfo info, List<DownloadOption> options) {
            mContext = context;
            tracks = DownloadSubtitles.tracksOf(info);
            mSpokenLanguage = SubgenOffer.spokenLanguage(TranscriptionAudio.spokenLanguage(info), info.getTitle());
            subtitleSpec = DownloadSubtitles.defaultSpec(context);
            mVideoId = video.videoId;
            // The format info carries the canonical title/author; the card may only have a partial one.
            String title = video.getTitle() != null ? video.getTitle() : info.getTitle();
            mTitle = title != null ? title : video.videoId;
            mAuthor = video.getAuthor() != null ? video.getAuthor() : info.getAuthor();
            // A card built from a download carries its local file:// thumbnail, which a new job cannot
            // fetch (the file goes with the deleted copy): only http(s) card images are used as is.
            String cardImage = video.getCardImageUrl();
            mThumb = cardImage != null && cardImage.startsWith("http") ? cardImage
                    : "https://i.ytimg.com/vi/" + video.videoId + "/hqdefault.jpg";
            this.options = options;
        }

        String title() {
            return mTitle;
        }

        String label(DownloadOption option) {
            return option.isAudioOnly() ? mContext.getString(R.string.mobile_download_audio_only) : option.qualityLabel;
        }

        String description(DownloadOption option) {
            String format = option.isWebm() ? "WEBM" : option.isAudioOnly() ? "M4A" : "MP4";
            String size = DownloadOptions.formatBytes(option.totalBytes);
            String description = size.isEmpty() ? format : format + MetaSeparator.DOT + size;
            if (alreadyHere(option)) {
                description += MetaSeparator.DOT + mContext.getString(R.string.mobile_download_already);
            }
            return description;
        }

        boolean alreadyHere(DownloadOption option) {
            DownloadItem existing = DownloadRegistry.instance(mContext).findDone(mVideoId, option.kind);
            return existing != null && (option.isAudioOnly()
                    || (existing.qualityLabel != null && existing.qualityLabel.equals(option.qualityLabel)));
        }

        /**
         * The language to make subtitles in on the phone after this download, or null: a video
         * download, with subtitles and "Generate subtitles on the phone" on in Settings, of a
         * video with no captions of its own on YouTube (translations don't count), in a build
         * that has generated subtitles.
         */
        @Nullable
        String generateLanguage(DownloadOption option) {
            if (skipGenerate || option.isAudioOnly() || !GeneratedCaptionsUi.isEnabled()
                    || !DownloadPrefs.isSubtitlesEnabled(mContext) || !DownloadPrefs.isSubtitleGenerateEnabled(mContext)) {
                return null;
            }
            for (SubtitleTrack track : tracks) {
                if (track.kind != SubtitleTrack.KIND_TRANSLATED) {
                    return null;
                }
            }
            String language = DownloadPrefs.getSubtitleGenerateLanguage(mContext);
            return SttCatalog.forLanguage(language) != null ? SttCatalog.normalizeLanguage(language)
                    : SubgenOffer.defaultLanguage(mSpokenLanguage, Locale.getDefault().getLanguage());
        }

        /**
         * {@link #generateLanguage}, as queued: only once the model is on the phone or the user
         * agreed to its download, so nothing large is fetched unasked (the share-sheet screen
         * never asks, so it only generates with a model already there).
         */
        @Nullable
        String queuedGenerateLanguage(DownloadOption option) {
            String language = generateLanguage(option);
            SttCatalog.Model model = language != null ? SttCatalog.forLanguage(language) : null;
            if (model == null || (!generateAgreed && SttStorage.missingBytes(mContext, model) > 0)) {
                return null;
            }
            return language;
        }

        DownloadItem enqueue(DownloadOption option) {
            DownloadItem item = DownloadItem.create(mVideoId, mTitle, mAuthor, mThumb, option);
            if (!option.isAudioOnly() && !SubtitlePicker.pick(tracks, subtitleSpec).isEmpty()) {
                item.subtitleSpec = subtitleSpec;
            }
            item.generateLanguage = queuedGenerateLanguage(option);
            MobileDownloadService.enqueue(mContext, item);
            return item;
        }
    }

    /**
     * A small file can finish while its "Download started" message is still up (next to a pill that
     * already says "Downloaded"); reword the message when that happens. The listener lets go after
     * the item ends or after a few seconds, whichever comes first.
     */
    private static void rewordWhenDone(Context context, DownloadItem item, String started, String size) {
        DownloadRegistry registry = DownloadRegistry.instance(context);
        Handler main = new Handler(Looper.getMainLooper());
        DownloadRegistry.Listener[] holder = new DownloadRegistry.Listener[1];
        Runnable release = () -> registry.removeListener(holder[0]);
        holder[0] = () -> {
            if (item.isDone()) {
                MobileSnackbar.replaceText(started, size.isEmpty()
                        ? context.getString(R.string.mobile_download_done)
                        : context.getString(R.string.mobile_download_done_size, size));
                release.run();
            } else if (item.isFailed()) {
                release.run();
            }
        };
        registry.addListener(holder[0]);
        main.postDelayed(release, REWORD_WINDOW_MS);
    }

    /** The Downloads tab, as the download notification opens it. */
    static void openDownloads(Context context) {
        context.startActivity(new Intent(context, MobileBrowseActivity.class)
                .setAction(MobileBrowseActivity.ACTION_OPEN_DOWNLOADS)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }
}
