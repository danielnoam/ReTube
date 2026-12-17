package com.newtube.mobile.summary;

import com.newtube.mobile.downloads.SrtWriter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A caption track as text for the AI: the cues joined into short paragraphs, each opened by the
 * time it starts ({@code [12:05]}), so a summary can point back into the video. Long videos are
 * thinned evenly - every second paragraph, every third, ... - rather than cut off at the end, so
 * the whole video is still covered.
 *
 * <p>Pure Java so it is unit-tested.</p>
 */
public final class Transcript {
    /** Roughly how much of the video one paragraph covers. */
    static final long PARAGRAPH_US = 30_000_000L;

    private Transcript() {
    }

    public static final class Text {
        public final String text;
        /** True when paragraphs were left out to fit {@code maxChars}. */
        public final boolean shortened;

        Text(String text, boolean shortened) {
            this.text = text;
            this.shortened = shortened;
        }
    }

    /** @return null when the cues hold no words */
    public static Text build(List<SrtWriter.Cue> cues, int maxChars) {
        List<String> paragraphs = paragraphs(cues);
        if (paragraphs.isEmpty()) {
            return null;
        }
        int total = length(paragraphs);
        if (total <= maxChars) {
            return new Text(join(paragraphs, 1), false);
        }
        for (int stride = 2; stride <= paragraphs.size(); stride++) {
            String joined = join(paragraphs, stride);
            if (joined.length() <= maxChars) {
                return new Text(joined, true);
            }
        }
        String first = paragraphs.get(0);
        return new Text(first.substring(0, Math.min(first.length(), maxChars)), true);
    }

    static List<String> paragraphs(List<SrtWriter.Cue> cues) {
        List<String> result = new ArrayList<>();
        StringBuilder current = null;
        long currentStart = 0;
        for (SrtWriter.Cue cue : cues) {
            String words = words(cue.lines);
            if (words.isEmpty()) {
                continue;
            }
            if (current == null || cue.startUs - currentStart >= PARAGRAPH_US) {
                if (current != null) {
                    result.add(current.toString());
                }
                currentStart = cue.startUs;
                current = new StringBuilder("[").append(time(cue.startUs)).append("] ").append(words);
            } else {
                current.append(' ').append(words);
            }
        }
        if (current != null) {
            result.add(current.toString());
        }
        return result;
    }

    /** The cue's lines as one line of words: the styling tags SrtWriter keeps (i, b, u) out. */
    static String words(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            String plain = line.replaceAll("</?[ibu]>", "").trim();
            if (plain.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(plain);
        }
        return out.toString();
    }

    /** "m:ss" under an hour, "h:mm:ss" from there. */
    public static String time(long timeUs) {
        long s = Math.max(0, timeUs / 1_000_000);
        return s >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static int length(List<String> paragraphs) {
        int total = 0;
        for (String p : paragraphs) {
            total += p.length() + 1;
        }
        return total;
    }

    private static String join(List<String> paragraphs, int stride) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < paragraphs.size(); i += stride) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(paragraphs.get(i));
        }
        return out.toString();
    }
}
