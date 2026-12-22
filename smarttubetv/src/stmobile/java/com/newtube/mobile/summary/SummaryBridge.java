package com.newtube.mobile.summary;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.VideoSummaries;
import com.newtube.mobile.ui.dialog.MobileAppDialogActivity;
import com.newtube.mobile.ui.update.MobileUpdateActivity;

import java.lang.ref.WeakReference;

/**
 * The phone's {@link VideoSummaries.Handler}: the card menu's "Summarize" opens the short summary.
 *
 * <p>The card menu is its own activity ({@link MobileAppDialogActivity}), closing as the row is
 * tapped, so the sheet can't go on it: it waits (a few frames, {@link #WAIT_MS} at most) for the
 * screen behind the menu to have the window again, and opens there. That screen is the last
 * resumed activity that isn't such an overlay, tracked here.</p>
 */
public final class SummaryBridge implements VideoSummaries.Handler {
    private static final long POLL_MS = 50;
    private static final long WAIT_MS = 2_500;

    private static SummaryBridge sInstance;

    private final Context mContext;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    @Nullable private WeakReference<Activity> mHost;
    @Nullable private Runnable mPending;

    private SummaryBridge(Context context) {
        mContext = context;
    }

    public static void install(@NonNull Application application) {
        if (sInstance != null) {
            return;
        }
        SummaryBridge bridge = new SummaryBridge(application);
        sInstance = bridge;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                if (!isOverlay(activity)) {
                    bridge.mHost = new WeakReference<>(activity);
                }
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {
                if (bridge.mHost != null && bridge.mHost.get() == activity) {
                    bridge.mHost = null;
                }
            }

            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
            }

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
            }
        });
        VideoSummaries.setHandler(bridge);
    }

    @Override
    public boolean isEnabled() {
        return SummaryPrefs.isEnabled(mContext);
    }

    @Override
    public void requestSummary(Context context, Video video) {
        if (mPending != null) {
            mMain.removeCallbacks(mPending);
        }
        long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        mPending = new Runnable() {
            @Override
            public void run() {
                Activity host = mHost != null ? mHost.get() : null;
                boolean usable = host != null && !host.isFinishing() && !host.isDestroyed();
                boolean late = SystemClock.uptimeMillis() >= deadline;
                if (usable && (host.hasWindowFocus() || late)) {
                    mPending = null;
                    show(host, video);
                } else if (!late) {
                    mMain.postDelayed(this, POLL_MS);
                } else {
                    mPending = null;
                }
            }
        };
        mMain.post(mPending);
    }

    private static void show(Activity host, Video video) {
        SummarySheet.create(host, video, SummaryPrompt.MODE_SHORT, 0, null,
                () -> PlaybackPresenter.instance(host).openVideo(video)).show();
    }

    private static boolean isOverlay(Activity activity) {
        return activity instanceof MobileAppDialogActivity || activity instanceof MobileUpdateActivity;
    }
}
