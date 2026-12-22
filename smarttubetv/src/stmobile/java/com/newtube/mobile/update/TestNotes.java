package com.newtube.mobile.update;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a pull request's description says to test, for a test build's sheet. Pull
 * requests should have a "## What to test" section (docs/releases/TEST-BUILDS.md); older ones say it
 * in other words, so this looks, in order, for:
 * <ol>
 *     <li>a section titled like "What to test" or "Try on the test build";</li>
 *     <li>a line with "To try:", "To test:" or "On a phone:", and the steps under it;</li>
 *     <li>a section titled like "Not tested" or "Not checked".</li>
 * </ol>
 * With none of them it is the description's first section, and {@link #listed} is false.
 *
 * <p>Numbered steps with their expected results as task list items ({@code - [ ] It stops}) are read
 * into {@link #steps}, which the sheet shows with a checkbox for each result. Anything else is only
 * {@link #text}, so a description written another way loses nothing.</p>
 */
public final class TestNotes {
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.+?)\\s*#*\\s*$");
    private static final Pattern TO_TEST = Pattern.compile(
            "\\b(what|how|things) to (test|check|try)\\b|^to (test|try)\\b|\\btry (it )?(on|in|with) the test build\\b|\\btest plan\\b|\\bmanual test",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_TESTED = Pattern.compile("\\b(not|never) (yet )?(tested|checked|verified)\\b|\\buntested\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TO_TRY_LINE = Pattern.compile("\\b(to (try|test)( it| this)?( (on|in|with) [^:]{1,40})?|on a (phone|device)):", Pattern.CASE_INSENSITIVE);
    private static final Pattern STEP = Pattern.compile("^\\d+[.)]\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(\\[[ xX]\\]\\s+)?");

    /** Empty when the description is. */
    public final String text;
    /** False: the description doesn't say what to test, and {@link #text} is its opening instead. */
    public final boolean listed;
    /** What stands before the first step ("Install this build first"); empty without steps. */
    public final String intro;
    /** Empty when the description has no steps with expected results. */
    public final List<Step> steps;

    /** One numbered step. {@code actions} and {@code expected} keep their {@code **bold**} marks. */
    public static final class Step {
        public final String title;
        public final List<String> actions = new ArrayList<>();
        /** What should happen: a checkbox each. */
        public final List<String> expected = new ArrayList<>();

        Step(String title) {
            this.title = title;
        }
    }

    private TestNotes(List<String> lines, boolean listed) {
        this.text = plain(lines);
        this.listed = listed;
        List<String> before = new ArrayList<>();
        List<Step> found = listed ? steps(lines, before) : Collections.emptyList();
        this.steps = Collections.unmodifiableList(found);
        this.intro = found.isEmpty() ? "" : plain(before);
    }

    static TestNotes parse(String body) {
        List<String> lines = lines(body);
        List<String> found = section(lines, TO_TEST);
        if (found.isEmpty()) {
            found = toTry(lines);
        }
        if (found.isEmpty()) {
            found = section(lines, NOT_TESTED);
        }
        return found.isEmpty() ? new TestNotes(opening(lines), false) : new TestNotes(found, true);
    }

    /**
     * The numbered steps, and in {@code before} what precedes them. Empty when none of them has an
     * expected result, or when there is something here this can't place.
     */
    private static List<Step> steps(List<String> lines, List<String> before) {
        int base = base(lines);
        List<Step> steps = new ArrayList<>();
        List<String> items = null; // where the last item went, for a line that carries it on
        boolean checks = false;
        boolean afterBlank = false;
        for (String line : lines) {
            if (line.trim().isEmpty()) {
                afterBlank = true;
                if (steps.isEmpty()) {
                    before.add(line);
                }
                continue;
            }
            int indent = indent(line) - base;
            String text = line.trim();
            Matcher step = STEP.matcher(text);
            Matcher bullet = BULLET.matcher(text);
            if (HEADING.matcher(line).matches()) {
                return Collections.emptyList();
            } else if (indent <= 0 && step.matches()) {
                steps.add(new Step(plain(Collections.singletonList(step.group(1)))));
                items = null;
            } else if (steps.isEmpty()) {
                before.add(line);
            } else if (indent <= 0) {
                return Collections.emptyList();
            } else if (bullet.find()) {
                Step last = steps.get(steps.size() - 1);
                boolean check = bullet.group(2) != null;
                checks |= check;
                items = check ? last.expected : last.actions;
                items.add(inline(text.substring(bullet.end())));
            } else if (items != null && !afterBlank) {
                items.set(items.size() - 1, items.get(items.size() - 1) + " " + inline(text));
            } else {
                items = steps.get(steps.size() - 1).actions;
                items.add(inline(text));
            }
            afterBlank = false;
        }
        return checks ? steps : Collections.emptyList();
    }

    /** The description without HTML comments, and up to the signature Claude Code puts at its end. */
    private static List<String> lines(String body) {
        List<String> out = new ArrayList<>();
        for (String line : body.replaceAll("(?s)<!--.*?-->", "").split("\r?\n")) {
            if (line.contains("Generated with [Claude Code]") || line.contains("Generated by [Claude Code]")) {
                break;
            }
            if (!line.matches("\\s*(-{3,}|\\*{3,}|_{3,})\\s*") && !line.matches("\\s*https://claude\\.ai/code/\\S+\\s*")) {
                out.add(line);
            }
        }
        return out;
    }

    /** What is under the first heading that matches, down to the next heading of its level or above. */
    private static List<String> section(List<String> lines, Pattern title) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher heading = HEADING.matcher(lines.get(i));
            if (!heading.matches() || !title.matcher(heading.group(2)).find()) {
                continue;
            }
            int end = i + 1;
            while (end < lines.size()) {
                Matcher next = HEADING.matcher(lines.get(end));
                if (next.matches() && next.group(1).length() <= heading.group(1).length()) {
                    break;
                }
                end++;
            }
            List<String> found = lines.subList(i + 1, end);
            if (!plain(found).isEmpty()) {
                return found;
            }
        }
        return Collections.emptyList();
    }

    /** "To try on the test build: ..." inside another section: the rest of the line and what is indented under it. */
    private static List<String> toTry(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher line = TO_TRY_LINE.matcher(lines.get(i));
            if (!line.find()) {
                continue;
            }
            List<String> found = new ArrayList<>();
            found.add(lines.get(i).substring(line.end()).replaceFirst("^[*_\\s]+", ""));
            boolean inBullet = BULLET.matcher(lines.get(i)).find();
            int indent = indent(lines.get(i));
            for (int j = i + 1; j < lines.size(); j++) {
                String next = lines.get(j);
                if (HEADING.matcher(next).matches() || (inBullet && !next.trim().isEmpty() && indent(next) <= indent)) {
                    break;
                }
                found.add(next);
            }
            if (!plain(found).isEmpty()) {
                return found;
            }
        }
        return Collections.emptyList();
    }

    private static List<String> opening(List<String> lines) {
        List<String> found = new ArrayList<>();
        for (String line : lines) {
            if (HEADING.matcher(line).matches()) {
                if (!plain(found).isEmpty()) {
                    break;
                }
            } else {
                found.add(line);
            }
        }
        return found;
    }

    /** The smallest indent of a line that says something. */
    private static int base(List<String> lines) {
        int base = Integer.MAX_VALUE;
        for (String line : lines) {
            if (!line.trim().isEmpty()) {
                base = Math.min(base, indent(line));
            }
        }
        return base;
    }

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        return i;
    }

    /** Markdown as plain text: bullets as dots, links as their words, no emphasis or code marks. */
    static String plain(List<String> lines) {
        int base = base(lines);
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            String text = line.substring(Math.min(base, indent(line)));
            Matcher heading = HEADING.matcher(text);
            if (heading.matches()) {
                text = heading.group(2);
            }
            text = inline(BULLET.matcher(text).replaceFirst("$1• ")).replace("**", "");
            out.append(text.replaceFirst("\\s+$", "")).append('\n');
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    /** One line without its links, code and emphasis marks; {@code **bold**} stays. */
    private static String inline(String text) {
        return text.replaceAll("!?\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("__|`", "")
                .replaceAll("(?<![\\w*])\\*([^*\\s][^*]*)\\*(?![\\w*])", "$1");
    }
}
