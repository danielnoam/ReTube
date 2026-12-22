package com.newtube.mobile.ui.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.text.Spanned;
import android.text.style.StyleSpan;

import com.newtube.mobile.update.Changelog;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/** Settings > About > Changelog: its row, its rows, and what the settings search makes of them. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ChangelogPageTest {
    private static final String LOG = "## 1.20.0 — 2026-12-22\n\n### New\n\n- **Bold** one.\n\n"
            + "## 1.19.0 — 2026-12-20\n\n### Fixed\n\n- Two.\n";

    private final Context mContext = RuntimeEnvironment.getApplication();

    @Test
    public void theRowIsRightBelowTestBuilds() {
        List<SettingsRow> rows = SettingsPages.build(mContext, SettingsPages.ABOUT).rows;
        int testBuilds = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (SettingsPages.TEST_BUILDS.equals(rows.get(i).page)) {
                testBuilds = i;
            }
        }
        assertTrue(testBuilds >= 0);
        assertEquals(SettingsPages.CHANGELOG, rows.get(testBuilds + 1).page);
    }

    @Test
    public void theInstalledVersionIsMarkedAndDated() throws IOException {
        List<String> headings = headings(versions(), "1.19.0-1");

        assertEquals("1.20.0\nDecember 22, 2026", headings.get(0));
        assertEquals("1.19.0   You have this\nDecember 20, 2026", headings.get(1));
    }

    @Test
    public void unreleasedChangesAreOnTopAndAreWhatATestBuildHas() throws IOException {
        List<Changelog.Version> versions = versions();
        versions.add(0, Changelog.parseUnreleased(new StringReader("### New\n\n- Next.\n")));

        List<String> headings = headings(versions, "1.20.0-1-test.abc1234");

        assertEquals("Not released yet   You have this", headings.get(0));
        assertEquals("1.20.0\nDecember 22, 2026", headings.get(1));
    }

    @Test
    public void markedWordsAreBold() {
        Spanned text = (Spanned) ChangelogPage.bullet(mContext, "A **bold** word, and 2 ** 3.");

        assertEquals("A bold word, and 2 ** 3.", text.toString());
        StyleSpan[] bold = text.getSpans(0, text.length(), StyleSpan.class);
        assertEquals(1, bold.length);
        assertEquals("bold", text.subSequence(text.getSpanStart(bold[0]), text.getSpanEnd(bold[0])).toString());
    }

    @Test
    public void saysSoWhenTheFileCantBeRead() {
        List<SettingsRow> rows = ChangelogPage.build(mContext, new ArrayList<>(), "1.20.0-1").rows;

        assertEquals(1, rows.size());
        assertEquals("The list of changes didn't load.", String.valueOf(rows.get(0).title));
    }

    @Test
    public void searchFindsTheRowButNoneOfItsLines() {
        SettingsSearch search = SettingsSearch.build(mContext);

        for (String query : new String[] {"changelog", "what's new", "release notes"}) {
            List<SettingsSearch.Entry> found = search.find(query);
            assertFalse(query, found.isEmpty());
            assertEquals(query, SettingsPages.CHANGELOG, found.get(0).opens);
        }
        for (SettingsSearch.Entry entry : search.find("changelog")) {
            assertFalse(SettingsPages.CHANGELOG.equals(entry.pageId));
        }
    }

    private List<String> headings(List<Changelog.Version> versions, String installed) {
        List<String> headings = new ArrayList<>();
        for (SettingsRow row : ChangelogPage.build(mContext, versions, installed).rows) {
            if (row.kind == SettingsRow.KIND_CHANGELOG_VERSION) {
                headings.add(String.valueOf(row.title).replace("\u200E", ""));
            }
        }
        return headings;
    }

    private static List<Changelog.Version> versions() throws IOException {
        return Changelog.parse(new StringReader(LOG));
    }
}
