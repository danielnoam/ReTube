package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.update.TestBuilds;
import com.newtube.mobile.update.TestChecks;
import com.newtube.mobile.update.TestNotes;

import java.util.Set;

/**
 * A test build's details, from the arrow on its row: the version, the steps to test with a checkbox
 * for each expected result ({@link TestChecks} keeps the ticks), and its download at the bottom.
 */
final class TestBuildSheet {
    /** How much of the window the sheet may take: the page stays in sight above it. */
    private static final float MAX_HEIGHT = 0.92f;

    private final Context mContext;
    private final TestBuilds.Build mBuild;
    private final BottomSheetDialog mDialog;
    private final TextView mIntro;
    private final LinearLayout mSteps;
    private final TextView mNote;
    private final TextView mWhat;
    private final View mFooter;
    private final MaterialButton mButton;

    /** {@code onAction}: the button was tapped, when it isn't to cancel. */
    TestBuildSheet(@NonNull Context context, @NonNull TestBuilds.Build build, @NonNull Runnable onAction) {
        mContext = context;
        mBuild = build;
        mDialog = new BottomSheetDialog(context);
        View content = LayoutInflater.from(context).inflate(R.layout.sheet_mobile_test_build, null);
        mIntro = content.findViewById(R.id.test_build_intro);
        mSteps = content.findViewById(R.id.test_build_steps);
        mNote = content.findViewById(R.id.test_build_note);
        mWhat = content.findViewById(R.id.test_build_what);
        mFooter = content.findViewById(R.id.test_build_footer);
        mButton = content.findViewById(R.id.test_build_button);
        ((TextView) content.findViewById(R.id.test_build_title)).setText(build.title);
        ((TextView) content.findViewById(R.id.test_build_version)).setText(build.versionName);
        mButton.setOnClickListener(v -> {
            TestBuilds.Dl state = TestBuilds.dlStateOf(mBuild);
            if (state == TestBuilds.Dl.DOWNLOADING) {
                TestBuilds.cancelDownload();
                return;
            }
            if (state == TestBuilds.Dl.READY) {
                mDialog.dismiss(); // what is in the way of installing is said on the page
            }
            onAction.run();
        });
        mDialog.setContentView(content);
        limitHeight();
        refresh();
        say(R.string.mobile_settings_test_build_what_loading);
    }

    void show() {
        mDialog.show();
        TestBuilds.loadNotes(mBuild, notes -> {
            if (mDialog.isShowing()) {
                show(notes);
            }
        });
    }

    void dismiss() {
        mDialog.dismiss();
    }

    /** The build's download moved. */
    void refresh() {
        TestBuildPages.SheetAction action = TestBuildPages.sheetAction(mContext, mBuild);
        mFooter.setVisibility(action != null ? View.VISIBLE : View.GONE);
        if (action != null) {
            mButton.setText(action.text);
            mButton.setEnabled(action.enabled);
            mButton.setIconResource(action.icon);
        }
    }

    void show(@Nullable TestNotes notes) {
        if (notes == null) {
            say(R.string.mobile_settings_test_build_what_failed);
        } else if (notes.text.isEmpty()) {
            say(R.string.mobile_settings_test_build_what_none);
        } else if (!notes.steps.isEmpty()) {
            mNote.setVisibility(View.GONE);
            setText(mIntro, notes.intro);
            showSteps(notes);
        } else {
            say(notes.listed ? R.string.mobile_settings_test_build_what : R.string.mobile_settings_test_build_what_changes);
            setText(mWhat, notes.text);
        }
    }

    private void say(int note) {
        mNote.setText(note);
        mNote.setVisibility(View.VISIBLE);
    }

    private static void setText(TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showSteps(TestNotes notes) {
        LayoutInflater inflater = LayoutInflater.from(mDialog.getContext());
        Set<String> ticked = TestChecks.ticked(mContext, mBuild);
        mSteps.removeAllViews();
        for (int i = 0; i < notes.steps.size(); i++) {
            TestNotes.Step step = notes.steps.get(i);
            View view = inflater.inflate(R.layout.item_mobile_test_build_step, mSteps, false);
            ((TextView) view.findViewById(R.id.test_build_step_number)).setText(String.valueOf(i + 1));
            ((TextView) view.findViewById(R.id.test_build_step_title)).setText(step.title);
            view.findViewById(R.id.test_build_step_rail).setVisibility(i + 1 < notes.steps.size() ? View.VISIBLE : View.INVISIBLE);
            ViewGroup items = view.findViewById(R.id.test_build_step_items);
            for (String action : step.actions) {
                TextView text = (TextView) inflater.inflate(R.layout.item_mobile_test_build_action, items, false);
                text.setText(bold(action));
                items.addView(text);
            }
            for (String expected : step.expected) {
                CheckBox check = (CheckBox) inflater.inflate(R.layout.item_mobile_test_build_check, items, false);
                String id = TestChecks.id(step, expected);
                check.setText(bold(expected));
                check.setChecked(ticked.contains(id));
                check.setOnCheckedChangeListener((v, checked) -> TestChecks.set(mContext, mBuild, id, checked));
                items.addView(check);
            }
            mSteps.addView(view);
        }
        mSteps.setVisibility(View.VISIBLE);
    }

    /** {@code **words**} in bold, without the marks. */
    static CharSequence bold(String text) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] parts = text.split("\\*\\*", -1);
        for (int i = 0; i < parts.length; i++) {
            int start = out.length();
            out.append(parts[i]);
            if (i % 2 == 1 && i + 1 < parts.length) {
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }

    /** Opens whole, up to {@link #MAX_HEIGHT} of the window, and again when the phone turns. */
    private void limitHeight() {
        BottomSheetBehavior<?> behavior = mDialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        View window = mDialog.findViewById(com.google.android.material.R.id.coordinator);
        if (window == null) {
            return;
        }
        window.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int max = Math.round((b - t) * MAX_HEIGHT);
            if (max > 0 && max != behavior.getMaxHeight()) {
                v.post(() -> {
                    behavior.setMaxHeight(max);
                    v.requestLayout();
                });
            }
        });
    }
}
