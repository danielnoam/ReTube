package com.newtube.mobile.update;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NEWTUBE(changelog): CHANGELOG.md read into versions of headed lists, for Settings > About >
 * Changelog. No Android here, so the tests read the repository's own files.
 *
 * <p>A version is {@code ## 1.20.0 — 2026-12-22}, its lists are {@code ### New} and the like with
 * {@code - } items (indented lines continue one). Text between the version and its first list is for
 * the repository's readers ("New since dn-1.19.0-1") and is left out. The notes in {@code changes/}
 * that aren't released yet have the same lists with no version above them.</p>
 */
public final class Changelog {
    /** ReTube's first own release; what is below it in the file is NewTube's history. */
    static final String OLDEST = "1.18.0";

    private static final Pattern VERSION = Pattern.compile("^## (\\d+\\.\\d+\\.\\d+)\\b(?:\\s*—\\s*([\\d-]+))?.*");
    private static final Pattern LEADING_VERSION = Pattern.compile("^(\\d+\\.\\d+\\.\\d+)(?:-.*)?$");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]+\\)");
    private static final Pattern DATE_ISO = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern DATE_DAY_FIRST = Pattern.compile("(\\d{2})-(\\d{2})-(\\d{4})");

    /** One list: "New" and its items, which keep their {@code **bold**} marks. */
    public static final class Section {
        public final String title;
        public final List<String> items = new ArrayList<>();

        Section(String title) {
            this.title = title;
        }
    }

    public static final class Version {
        /** Null: merged, but in no release yet. */
        @Nullable public final String name;
        /** {year, month 1-12, day}, or null when the file gives none. */
        @Nullable public final int[] date;
        public final List<Section> sections = new ArrayList<>();

        Version(@Nullable String name, @Nullable int[] date) {
            this.name = name;
            this.date = date;
        }

        /** The list with this title: two notes files with a "New" each make one list. */
        private Section section(String title) {
            for (Section section : sections) {
                if (section.title.equals(title)) {
                    return section;
                }
            }
            Section section = new Section(title);
            sections.add(section);
            return section;
        }
    }

    private Changelog() {
    }

    /** The versions of a changelog file from {@link #OLDEST} on, in the file's order (newest first). */
    @NonNull
    public static List<Version> parse(@NonNull Reader changelog) throws IOException {
        List<Version> versions = new ArrayList<>();
        BufferedReader reader = new BufferedReader(changelog);
        Version version = null;
        Section section = null;
        for (String line; (line = reader.readLine()) != null; ) {
            if (line.startsWith("## ")) {
                Matcher heading = VERSION.matcher(line);
                section = null;
                version = null;
                if (heading.matches()) {
                    if (compare(heading.group(1), OLDEST) < 0) {
                        break;
                    }
                    version = new Version(heading.group(1), date(heading.group(2)));
                    versions.add(version);
                }
            } else if (version != null) {
                section = readLine(version, section, line);
            }
        }
        return versions;
    }

    /** The notes that wait in changes/, all in one text, as one version without a name; null when there are none. */
    @Nullable
    public static Version parseUnreleased(@NonNull Reader notes) throws IOException {
        Version version = new Version(null, null);
        BufferedReader reader = new BufferedReader(notes);
        Section section = null;
        for (String line; (line = reader.readLine()) != null; ) {
            section = readLine(version, section, line);
        }
        for (int i = version.sections.size() - 1; i >= 0; i--) {
            if (version.sections.get(i).items.isEmpty()) {
                version.sections.remove(i);
            }
        }
        // Each file starts its own lists, so their order is by chance: New, Changed, Fixed, Removed.
        Collections.sort(version.sections, (a, b) -> Integer.compare(order(a.title), order(b.title)));
        return version.sections.isEmpty() ? null : version;
    }

    private static int order(String title) {
        switch (title) {
            case "New":
                return 0;
            case "Changed":
                return 1;
            case "Fixed":
                return 2;
            default:
                return 3;
        }
    }

    /** Takes in one line; returns the list that the next line belongs to. */
    @Nullable
    private static Section readLine(Version version, @Nullable Section section, String line) {
        if (line.startsWith("### ")) {
            return version.section(line.substring(4).trim());
        }
        if (section == null) {
            return null;
        }
        if (line.startsWith("- ")) {
            section.items.add(plain(line.substring(2)));
        } else if (line.startsWith("  ") && !line.trim().isEmpty() && !section.items.isEmpty()) {
            int last = section.items.size() - 1;
            section.items.set(last, section.items.get(last) + " " + plain(line));
        }
        return section;
    }

    private static String plain(String text) {
        return LINK.matcher(text.replace("`", "")).replaceAll("$1").trim();
    }

    @Nullable
    private static int[] date(@Nullable String text) {
        if (text == null) {
            return null;
        }
        Matcher iso = DATE_ISO.matcher(text);
        if (iso.matches()) {
            return new int[] {Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3))};
        }
        Matcher dayFirst = DATE_DAY_FIRST.matcher(text); // CHANGELOG.es.md
        if (dayFirst.matches()) {
            return new int[] {Integer.parseInt(dayFirst.group(3)), Integer.parseInt(dayFirst.group(2)), Integer.parseInt(dayFirst.group(1))};
        }
        return null;
    }

    /** {@code versions} with each one that {@code translated} also has in its translation. */
    @NonNull
    public static List<Version> translate(@NonNull List<Version> versions, @NonNull List<Version> translated) {
        Map<String, Version> byName = new HashMap<>();
        for (Version version : translated) {
            byName.put(version.name, version);
        }
        List<Version> result = new ArrayList<>();
        for (Version version : versions) {
            Version other = byName.get(version.name);
            result.add(other != null ? other : version);
        }
        return result;
    }

    /**
     * The entry the installed build is: what isn't released yet when the build has any of it (a test
     * build), else its version's ("1.20.0-1" and "1.20.0-1-test.abc1234" are 1.20.0).
     */
    @Nullable
    public static Version installed(@NonNull List<Version> versions, @NonNull String versionName) {
        if (!versions.isEmpty() && versions.get(0).name == null) {
            return versions.get(0);
        }
        Matcher base = LEADING_VERSION.matcher(versionName);
        if (base.matches()) {
            for (Version version : versions) {
                if (base.group(1).equals(version.name)) {
                    return version;
                }
            }
        }
        return null;
    }

    private static int compare(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int order = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }
}
