package com.newtube.mobile.summary;

import android.content.Context;
import android.os.Build;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.newtube.mobile.downloads.SrtWriter;
import com.newtube.mobile.downloads.StreamFetcher;
import com.newtube.mobile.downloads.SubtitleTrack;
import com.newtube.mobile.player.Media3SourceFactory;
import com.newtube.mobile.player.MediaHttpClient;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import okhttp3.OkHttpClient;

/**
 * Makes a summary: the video's format info (its caption tracks), the best track as text, the
 * prompt, the AI's answer, the cache. Runs off the main thread and answers on it.
 *
 * <p>A card's summary (the video isn't open) asks for the format info as a speculative walk, so it
 * leaves the playing video's routing state alone, like the next-video preload. The watch page's
 * summary reads the format info the player already holds (a cache hit).</p>
 */
public final class Summarizer {
    public interface Callback {
        void onSummary(SummaryResult result);

        void onError(SummaryException error);
    }

    /** A caption track is a few hundred KB at most; anything past this is not one. */
    private static final int MAX_VTT_CHARS = 4_000_000;

    private Summarizer() {
    }

    /** @param speculative true when the video isn't the one playing (a card) */
    public static Disposable summarize(Context context, Video video, int mode, boolean speculative, Callback callback) {
        Context app = context.getApplicationContext();
        String language = languageName(context, SummaryPrefs.getLanguage(app));
        return Observable.fromCallable(() -> make(app, video, mode, speculative, language))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(callback::onSummary, error -> callback.onError(error instanceof SummaryException
                        ? (SummaryException) error : new SummaryException(SummaryException.Problem.NETWORK)));
    }

    /** A tiny request with the key in Settings: the service's name when it works. */
    public static Disposable checkKey(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        return Observable.fromCallable(() -> {
                    Setup setup = setup(app);
                    String answer = AiClient.run(client(), setup.service, AiClient.build(setup.service, setup.baseUrl,
                            setup.model, setup.key, "Reply with the JSON object {\"summary\": \"ok\"} and nothing else.", "Check."));
                    return SummaryResult.parse(answer, SummaryPrompt.MODE_SHORT, 0, serviceName(app, setup.service));
                })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(callback::onSummary, error -> callback.onError(error instanceof SummaryException
                        ? (SummaryException) error : new SummaryException(SummaryException.Problem.NETWORK)));
    }

    private static final class Setup {
        final AiService service;
        final String key;
        final String model;
        final String baseUrl;

        Setup(AiService service, String key, String model, String baseUrl) {
            this.service = service;
            this.key = key;
            this.model = model;
            this.baseUrl = baseUrl;
        }
    }

    private static Setup setup(Context app) throws SummaryException {
        String key = SummaryPrefs.getApiKey(app);
        if (key.isEmpty()) {
            throw new SummaryException(SummaryException.Problem.NO_KEY);
        }
        AiService service = SummaryPrefs.getService(app);
        if (service == null) {
            throw new SummaryException(SummaryException.Problem.UNKNOWN_SERVICE);
        }
        String model = SummaryPrefs.getModel(app, service);
        String baseUrl = SummaryPrefs.getBaseUrl(app, service);
        if (model.isEmpty() || !baseUrl.startsWith("https://")) {
            throw new SummaryException(SummaryException.Problem.NEEDS_SETUP);
        }
        return new Setup(service, key, model, baseUrl);
    }

    private static SummaryResult make(Context app, Video video, int mode, boolean speculative, String language)
            throws SummaryException {
        Setup setup = setup(app);
        String languageTag = SummaryPrefs.getLanguage(app);
        SummaryResult cached = SummaryCache.get(app, video.videoId, mode, languageTag);
        if (cached != null) {
            return cached;
        }

        MediaItemFormatInfo info;
        try {
            info = speculative
                    ? YouTubeMediaItemService.instance().getSpeculativeFormatInfo(video.videoId)
                    : YouTubeMediaItemService.instance().getFormatInfoObserve(video.videoId).blockingFirst();
        } catch (RuntimeException e) {
            throw new SummaryException(SummaryException.Problem.NETWORK);
        }
        if (info == null || info.isUnplayable()) {
            throw new SummaryException(SummaryException.Problem.NOT_AVAILABLE);
        }

        SubtitleTrack track = pickTrack(SubtitleTrack.from(info.getSubtitles()));
        if (track == null) {
            throw new SummaryException(SummaryException.Problem.NO_CAPTIONS);
        }
        String vtt = new StreamFetcher(Media3SourceFactory.MEDIA_USER_AGENT).fetchText(track.url, MAX_VTT_CHARS);
        if (vtt == null) {
            throw new SummaryException(SummaryException.Problem.NETWORK);
        }
        List<SrtWriter.Cue> cues = SrtWriter.readCues(vtt, track.kind == SubtitleTrack.KIND_AUTO);
        Transcript.Text transcript = Transcript.build(cues, SummaryPrompt.transcriptChars(mode));
        if (transcript == null) {
            throw new SummaryException(SummaryException.Problem.NO_CAPTIONS);
        }

        long lengthSeconds = parseSeconds(info.getLengthSeconds());
        String title = video.title != null ? video.title : info.getTitle();
        String channel = video.author != null ? video.author : info.getAuthor();
        String user = SummaryPrompt.user(title, channel, lengthSeconds, info.getDescription(), transcript);
        String answer = AiClient.run(client(), setup.service, AiClient.build(setup.service, setup.baseUrl,
                setup.model, setup.key, SummaryPrompt.system(mode, language), user));
        SummaryResult result = SummaryResult.parse(answer, mode, lengthSeconds * 1000, serviceName(app, setup.service));
        NetPath.log("summary video=" + video.videoId + " mode=" + mode + " service=" + setup.service.id
                + " track=" + track.fileTag() + " chars=" + transcript.text.length() + (transcript.shortened ? " shortened" : ""));
        SummaryCache.put(app, video.videoId, mode, languageTag, result);
        return result;
    }

    /**
     * The track to read: the creator's captions in the language spoken (the language of YouTube's
     * auto-generated track), else the creator's first, else the auto-generated one. Machine
     * translations never: the AI translates better, into the language asked for.
     */
    @Nullable
    static SubtitleTrack pickTrack(List<SubtitleTrack> tracks) {
        SubtitleTrack auto = null;
        SubtitleTrack firstManual = null;
        for (SubtitleTrack track : tracks) {
            if (track.kind == SubtitleTrack.KIND_AUTO && auto == null) {
                auto = track;
            } else if (track.kind == SubtitleTrack.KIND_MANUAL && firstManual == null) {
                firstManual = track;
            }
        }
        if (auto != null) {
            String spoken = SubtitleTrack.primary(auto.language);
            for (SubtitleTrack track : tracks) {
                if (track.kind == SubtitleTrack.KIND_MANUAL && SubtitleTrack.primary(track.language).equals(spoken)) {
                    return track;
                }
            }
        }
        return firstManual != null ? firstManual : auto;
    }

    /** The language to write in, as an English name: the one picked, else the app's. */
    static String languageName(Context context, String tag) {
        Locale locale = tag.isEmpty() ? appLocale(context) : Locale.forLanguageTag(tag);
        String name = locale.getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() ? "English" : name;
    }

    public static Locale appLocale(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return context.getResources().getConfiguration().getLocales().get(0);
        }
        return context.getResources().getConfiguration().locale;
    }

    public static String serviceName(Context context, AiService service) {
        return service.displayName != null ? service.displayName
                : context.getString(com.liskovsoft.smartyoutubetv2.tv.R.string.mobile_summary_service_custom);
    }

    private static long parseSeconds(@Nullable String value) {
        try {
            return value != null ? Long.parseLong(value.trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * The media client (no InnerTube interceptors, the app's proxy kept) with room for a model to
     * think: its 4 s read timeout is for media, and an answer can take half a minute.
     */
    private static OkHttpClient client() {
        return MediaHttpClient.create(OkHttpManager.instance().getClient()).newBuilder()
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS)
                .build();
    }
}
