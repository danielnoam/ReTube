package com.newtube.mobile.ui.settings;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.update.TestBuilds;
import com.newtube.mobile.update.TestNotes;

/**
 * A test build's version and what to test in it, over the Test builds page. Its row's arrow pulls it
 * out: the panel slides in from the right with that arrow, turned around, on its left edge. The arrow,
 * a tap beside the panel and Back all close it.
 *
 * <p>The page behind fades instead of getting a scrim: the page doesn't reach under the system bars,
 * and a scrim would stop at their edge (CLAUDE.md, edge-to-edge).</p>
 */
final class TestBuildPanel {
    private static final long SLIDE_MS = 250;
    private static final float PAGE_ALPHA = 0.3f;

    private final View mPage;
    private final FrameLayout mOverlay;
    private final View mSlider;
    private final View mBody;
    private final View mHandle;
    private final View mArrow;
    private final TextView mTitle;
    private final TextView mVersion;
    private final TextView mNote;
    private final TextView mWhat;
    /** Enabled while the panel is open. */
    private final OnBackPressedCallback mBack = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            close();
        }
    };
    @Nullable private TestBuilds.Build mBuild;

    /** {@code root} holds {@code page} and gets the panel on top of it. */
    TestBuildPanel(@NonNull FrameLayout root, @NonNull View page) {
        mPage = page;
        mOverlay = new FrameLayout(root.getContext());
        mOverlay.setVisibility(View.GONE);
        mOverlay.setOnClickListener(v -> close());
        mOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        mSlider = LayoutInflater.from(root.getContext()).inflate(R.layout.view_test_build_panel, mOverlay, false);
        mOverlay.addView(mSlider);
        root.addView(mOverlay, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        mBody = mSlider.findViewById(R.id.test_build_panel_body);
        mHandle = mSlider.findViewById(R.id.test_build_panel_handle);
        mArrow = mSlider.findViewById(R.id.test_build_panel_arrow);
        mTitle = mSlider.findViewById(R.id.test_build_panel_title);
        mVersion = mSlider.findViewById(R.id.test_build_panel_version);
        mNote = mSlider.findViewById(R.id.test_build_panel_note);
        mWhat = mSlider.findViewById(R.id.test_build_panel_what);
        mHandle.setOnClickListener(v -> close());
        // Turned sideways, the arrow is no longer beside its row.
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (isOpen() && or - ol > 0 && r - l != or - ol) {
                root.post(this::hide);
            }
        });
    }

    OnBackPressedCallback backCallback() {
        return mBack;
    }

    boolean isOpen() {
        return mBuild != null;
    }

    void open(@NonNull TestBuilds.Build build, @NonNull View arrow) {
        if (isOpen()) {
            return;
        }
        mBuild = build;
        mBack.setEnabled(true);
        mTitle.setText(build.title);
        mVersion.setText(build.versionName);
        mBody.scrollTo(0, 0);
        show(R.string.mobile_settings_test_build_what_loading, null);
        TestBuilds.loadNotes(build, notes -> {
            if (mBuild == build) {
                show(notes);
            }
        });

        // The tab starts exactly over the row's arrow.
        int[] arrowAt = new int[2];
        int[] pageAt = new int[2];
        arrow.getLocationInWindow(arrowAt);
        mPage.getLocationInWindow(pageAt);
        int handleHeight = mHandle.getLayoutParams().height;
        float y = arrowAt[1] - pageAt[1] + (arrow.getHeight() - handleHeight) / 2f;
        mHandle.setTranslationY(Math.max(0, Math.min(y, mPage.getHeight() - handleHeight)));

        mPage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        mOverlay.setVisibility(View.VISIBLE);
        mSlider.animate().cancel();
        mSlider.setTranslationX(closedX());
        mArrow.setRotation(0);
        slide(0, 180, PAGE_ALPHA).withEndAction(mHandle::requestFocus);
    }

    void close() {
        if (!isOpen()) {
            return;
        }
        mBuild = null;
        mBack.setEnabled(false);
        slide(closedX(), 0, 1).withEndAction(this::hide);
    }

    /** Only the tab is left on the screen. */
    private float closedX() {
        return mPage.getWidth() - ((FrameLayout.LayoutParams) mSlider.getLayoutParams()).getMarginStart()
                - mHandle.getLayoutParams().width;
    }

    private android.view.ViewPropertyAnimator slide(float x, float arrowRotation, float pageAlpha) {
        FastOutSlowInInterpolator curve = new FastOutSlowInInterpolator();
        mArrow.animate().rotation(arrowRotation).setDuration(SLIDE_MS).setInterpolator(curve);
        mPage.animate().alpha(pageAlpha).setDuration(SLIDE_MS).setInterpolator(curve);
        return mSlider.animate().translationX(x).setDuration(SLIDE_MS).setInterpolator(curve);
    }

    private void hide() {
        mBuild = null;
        mBack.setEnabled(false);
        mPage.animate().cancel();
        mPage.setAlpha(1);
        mPage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        mOverlay.setVisibility(View.GONE);
    }

    private void show(@Nullable TestNotes notes) {
        if (notes == null) {
            show(R.string.mobile_settings_test_build_what_failed, null);
        } else if (notes.text.isEmpty()) {
            show(R.string.mobile_settings_test_build_what_none, null);
        } else {
            show(notes.listed ? 0 : R.string.mobile_settings_test_build_what_changes, notes.text);
        }
    }

    private void show(int note, @Nullable String what) {
        mNote.setVisibility(note != 0 ? View.VISIBLE : View.GONE);
        if (note != 0) {
            mNote.setText(note);
        }
        mWhat.setVisibility(what != null ? View.VISIBLE : View.GONE);
        mWhat.setText(what);
    }
}
