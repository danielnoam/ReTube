package com.newtube.mobile.update;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** CHANGELOG.md as the Changelog page reads it, the repository's own files included. */
public class ChangelogTest {
    private static final String LOG = "# Changelog\n\nIntro.\n\n"
            + "## 1.20.0 — 2026-12-22\n\nNew since dn-1.19.0-1.\n\n"
            + "### New\n\n- **Bold** one, that\n  wraps with `code` and a [link](https://example.org).\n- Two.\n\n"
            + "### Fixed\n\n- Three.\n\n"
            + "## 1.19.0 — 22-11-2026\n\n### New\n\n- Four.\n\n"
            + "## 1.17.1 — 2026-10-22 — Pepe Viyuela Edition\n\n### Fixed\n\n- NewTube's.\n";

    @Test
    public void readsVersionsWithTheirListsAndLeavesOutTheIntro() throws IOException {
        List<Changelog.Version> versions = parse(LOG);

        assertEquals(Arrays.asList("1.20.0", "1.19.0"), names(versions));
        Changelog.Version newest = versions.get(0);
        assertArrayEquals(new int[] {2026, 12, 22}, newest.date);
        assertEquals("New", newest.sections.get(0).title);
        assertEquals(Arrays.asList("**Bold** one, that wraps with code and a link.", "Two."), newest.sections.get(0).items);
        assertEquals(Collections.singletonList("Three."), newest.sections.get(1).items);
        assertArrayEquals("the Spanish file's dates", new int[] {2026, 11, 22}, versions.get(1).date);
    }

    @Test
    public void unreleasedNotesOfTwoBranchesMakeOneListEach() throws IOException {
        Changelog.Version unreleased = Changelog.parseUnreleased(new StringReader(
                "### Fixed\n\n- A fix.\n\n### New\n\n- From a.\n\n### New\n\n- From b.\n"));

        assertNull(unreleased.name);
        assertEquals("New", unreleased.sections.get(0).title);
        assertEquals(Arrays.asList("From a.", "From b."), unreleased.sections.get(0).items);
        assertEquals("Fixed", unreleased.sections.get(1).title);
        assertNull(Changelog.parseUnreleased(new StringReader("\n")));
    }

    @Test
    public void releasesAndTestBuildsAreTheirBaseVersion() throws IOException {
        List<Changelog.Version> versions = parse(LOG);

        for (String name : new String[] {"1.20.0", "1.20.0-1", "1.20.0-12", "1.20.0-1-test.abc1234"}) {
            assertSame(name, versions.get(0), Changelog.installed(versions, name));
        }
        assertSame(versions.get(1), Changelog.installed(versions, "1.19.0-1"));
        assertNull(Changelog.installed(versions, "1.21.0-1"));
        assertNull(Changelog.installed(new ArrayList<>(), "1.20.0-1"));
    }

    @Test
    public void aBuildWithUnreleasedChangesIsThatEntry() throws IOException {
        List<Changelog.Version> versions = parse(LOG);
        versions.add(0, Changelog.parseUnreleased(new StringReader("### New\n\n- Next.\n")));

        assertSame(versions.get(0), Changelog.installed(versions, "1.20.0-1-test.abc1234"));
    }

    @Test
    public void aVersionWithoutATranslationStaysInEnglish() throws IOException {
        List<Changelog.Version> versions = parse(LOG);
        List<Changelog.Version> translated = parse("## 1.19.0 — 22-11-2026\n\n### Novedades\n\n- Cuatro.\n");

        List<Changelog.Version> result = Changelog.translate(versions, translated);

        assertEquals(Arrays.asList("1.20.0", "1.19.0"), names(result));
        assertEquals("New", result.get(0).sections.get(0).title);
        assertEquals("Novedades", result.get(1).sections.get(0).title);
    }

    @Test
    public void theRepositorysFilesReadWell() throws IOException {
        for (String file : new String[] {"CHANGELOG.md", "CHANGELOG.es.md"}) {
            try (Reader reader = new InputStreamReader(new FileInputStream(root(file)), StandardCharsets.UTF_8)) {
                List<Changelog.Version> versions = Changelog.parse(reader);
                assertEquals(file, "1.18.0", versions.get(versions.size() - 1).name);
                assertTrue(file, versions.size() >= 3);
                for (Changelog.Version version : versions) {
                    assertTrue(file + " " + version.name, version.date != null && !version.sections.isEmpty());
                    for (Changelog.Section section : version.sections) {
                        assertFalse(file + " " + version.name + " " + section.title, section.items.isEmpty());
                    }
                }
            }
        }
    }

    /** Gradle runs the tests in the module's folder. */
    private static File root(String name) {
        File file = new File("..", name);
        return file.exists() ? file : new File(name);
    }

    private static List<Changelog.Version> parse(String text) throws IOException {
        return Changelog.parse(new StringReader(text));
    }

    private static List<String> names(List<Changelog.Version> versions) {
        List<String> names = new ArrayList<>();
        for (Changelog.Version version : versions) {
            names.add(version.name);
        }
        return names;
    }
}
