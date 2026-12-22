package com.newtube.mobile.update;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The expected results ticked in a test build's sheet. Kept on the phone only, by tag and commit:
 * testing leaves the app and installs the build halfway, and a push remakes the build under the same
 * tag, where everything is to be checked again.
 */
public final class TestChecks {
    private TestChecks() {
    }

    /** One result, by its words: editing another step of the description leaves its tick alone. */
    public static String id(TestNotes.Step step, String expected) {
        return step.title + "\n" + expected;
    }

    public static Set<String> ticked(Context context, TestBuilds.Build build) {
        // A copy: SharedPreferences' own set must not be changed.
        return new HashSet<>(prefs(context).getStringSet(key(build), new HashSet<>()));
    }

    public static void set(Context context, TestBuilds.Build build, String id, boolean ticked) {
        Set<String> all = ticked(context, build);
        if (ticked ? !all.add(id) : !all.remove(id)) {
            return;
        }
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (isGone(key, build, TestBuilds.builds())) {
                edit.remove(key);
            }
        }
        edit.putStringSet(key(build), all).apply();
    }

    /** Ticks of an older commit of this build, or of a build that is no longer listed. */
    private static boolean isGone(String key, TestBuilds.Build build, @Nullable List<TestBuilds.Build> listed) {
        if (key.startsWith(build.tag + "@")) {
            return !key.equals(key(build));
        }
        if (listed == null || listed.isEmpty()) {
            return false;
        }
        for (TestBuilds.Build other : listed) {
            if (key.equals(key(other))) {
                return false;
            }
        }
        return true;
    }

    private static String key(TestBuilds.Build build) {
        return build.tag + "@" + build.commit;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("retube_test_checks", Context.MODE_PRIVATE);
    }
}
