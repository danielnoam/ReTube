package com.newtube.mobile.subgen;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.text.Cue;
import androidx.media3.ui.SubtitleView;

import com.newtube.mobile.player.Media3SubtitleManager;

import java.util.Collections;
import java.util.List;

/**
 * Shows generated subtitles in the player's own {@link SubtitleView}, so they get the user's
 * caption style, size and position like any other track.
 *
 * <p>They aren't a media3 text track: adding one would mean rebuilding and re-preparing the
 * media source mid-playback. Instead, while showing, the overlay mutes the player's cue path
 * ({@link Media3SubtitleManager#setExternalCues}) and sets the line for the current position
 * itself, about ten times a second. While a job for this video is running, new lines appear as
 * they are made.
 */
public final class GeneratedCaptionsOverlay implements SubgenJobs.Listener {
    private static final long TICK_MS = 100;

    public interface Host {
        long positionMs();

        @Nullable
        String videoId();
    }

    private final Context mContext;
    private final SubtitleView mView;
    private final Media3SubtitleManager mManager;
    private final Host mHost;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mTick = this::tick;
    @Nullable private String mVideoId;
    @Nullable private String mLanguage;
    private List<SubCue> mCues = Collections.emptyList();
    @Nullable private SubCue mShown;

    public GeneratedCaptionsOverlay(Context context, SubtitleView view, Media3SubtitleManager manager, Host host) {
        mContext = context.getApplicationContext();
        mView = view;
        mManager = manager;
        mHost = host;
    }

    /** Shows {@code language}'s generated lines for {@code videoId} (saved, or from the running job). */
    public void show(String videoId, String language) {
        mVideoId = videoId;
        mLanguage = language;
        SubgenJobs.Job job = SubgenJobs.forVideo(videoId);
        if (job != null && job.model.language.equals(language) && job.isActive()) {
            mCues = job.cues();
        } else {
            mCues = SubgenJobs.load(mContext, videoId, language);
        }
        mShown = null;
        mManager.setExternalCues(true);
        SubgenJobs.addListener(this);
        mHandler.removeCallbacks(mTick);
        mHandler.post(mTick);
    }

    public void hide() {
        if (mVideoId == null) {
            return;
        }
        mVideoId = null;
        mLanguage = null;
        mCues = Collections.emptyList();
        mShown = null;
        mHandler.removeCallbacks(mTick);
        SubgenJobs.removeListener(this);
        mView.setCues(Collections.emptyList());
        mManager.setExternalCues(false);
    }

    public boolean isShowing() {
        return mVideoId != null;
    }

    public boolean isShowing(@Nullable String videoId, String language) {
        return mVideoId != null && mVideoId.equals(videoId) && language.equals(mLanguage);
    }

    @Nullable
    public String language() {
        return mLanguage;
    }

    @Override
    public void onJobChanged(SubgenJobs.Job job) {
        if (job.videoId.equals(mVideoId) && job.model.language.equals(mLanguage)) {
            mCues = job.isActive() || job.phase != SubgenJobs.Phase.DONE
                    ? job.cues() : SubgenJobs.load(mContext, job.videoId, job.model.language);
        }
    }

    private void tick() {
        if (mVideoId == null) {
            return;
        }
        if (!mVideoId.equals(mHost.videoId())) {
            hide(); // another video started: its own captions take over
            return;
        }
        SubCue cue = SubCue.at(mCues, mHost.positionMs());
        if (cue != mShown) {
            mShown = cue;
            mView.setCues(cue != null
                    ? Collections.singletonList(new Cue.Builder().setText(cue.text).build())
                    : Collections.emptyList());
        }
        mHandler.postDelayed(mTick, TICK_MS);
    }
}
