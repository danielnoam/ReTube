package com.newtube.mobile.downloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class DownloadOptionsTest {
    private static final FakeMediaFormat AAC = FakeMediaFormat.audio("140", 129_000, 5_000_000);

    @Test
    public void offersOneAvcRungPerHeightTallestFirstPlusAudio() {
        List<MediaFormat> adaptive = Arrays.asList(
                FakeMediaFormat.video("134", 360, 400_000, 20_000_000),
                FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.video("136", 720, 1_200_000, 60_000_000),
                FakeMediaFormat.vp9("248", 1080, 2_000_000, 100_000_000),
                FakeMediaFormat.vp9("271", 1440, 5_000_000, 300_000_000),
                FakeMediaFormat.opus("251", 140_000, 6_000_000),
                AAC);

        List<DownloadOption> options = DownloadOptions.build(adaptive, null);

        assertEquals(4, options.size());
        assertEquals("1080p", options.get(0).qualityLabel);
        assertEquals("720p", options.get(1).qualityLabel);
        assertEquals("360p", options.get(2).qualityLabel);
        assertTrue(options.get(3).isAudioOnly());
        assertEquals(125_000_000L, options.get(0).totalBytes);
        assertEquals(5_000_000L, options.get(3).totalBytes);
        assertSame(AAC, options.get(0).audio);
        assertFalse(options.get(0).isProgressive());
    }

    @Test
    public void vp9RungsAboveTheTallestAvcComeAsWebmWithOpus() {
        FakeMediaFormat opus = FakeMediaFormat.opus("251", 140_000, 6_000_000);
        FakeMediaFormat vp9_1440 = FakeMediaFormat.vp9("271", 1440, 5_000_000, 300_000_000);
        FakeMediaFormat vp9_2160 = FakeMediaFormat.vp9("313", 2160, 12_000_000, 700_000_000);
        List<MediaFormat> adaptive = Arrays.asList(
                FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.vp9("248", 1080, 2_000_000, 100_000_000),
                vp9_1440, vp9_2160, opus, AAC);

        List<DownloadOption> options = DownloadOptions.build(adaptive, null, true);

        assertEquals(4, options.size());
        assertSame(vp9_2160, options.get(0).video);
        assertSame(opus, options.get(0).audio);
        assertTrue(options.get(0).isWebm());
        assertEquals(706_000_000L, options.get(0).totalBytes);
        assertSame(vp9_1440, options.get(1).video);
        assertEquals("1080p", options.get(2).qualityLabel);
        assertFalse(options.get(2).isWebm());
        assertTrue(options.get(3).isAudioOnly());
        assertFalse(options.get(3).isWebm());
    }

    @Test
    public void noWebmWithoutOpusHdrOrMuxerSupport() {
        List<MediaFormat> noOpus = Arrays.asList(FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.vp9("271", 1440, 5_000_000, 300_000_000), AAC);
        assertEquals(2, DownloadOptions.build(noOpus, null, true).size());

        FakeMediaFormat hdr = new FakeMediaFormat("337", "video/webm; codecs=\"vp09.02.51.10.01.09.16.09.00\"",
                2160, 20_000_000, 900_000_000);
        FakeMediaFormat hdrLabel = FakeMediaFormat.vp9("336", 1440, 9_000_000, 400_000_000).label("1440p60 HDR");
        List<MediaFormat> hdrOnly = Arrays.asList(FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                hdr, hdrLabel, FakeMediaFormat.opus("251", 140_000, 6_000_000), AAC);
        assertEquals(2, DownloadOptions.build(hdrOnly, null, true).size());

        List<MediaFormat> sdr = Arrays.asList(FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.vp9("271", 1440, 5_000_000, 300_000_000), FakeMediaFormat.opus("251", 140_000, 6_000_000), AAC);
        assertEquals(2, DownloadOptions.build(sdr, null, false).size());
    }

    @Test
    public void theOpusTrackIsTheSameLanguageAsTheAacPick() {
        FakeMediaFormat aac = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.4").lang("en (original)");
        FakeMediaFormat opusDub = FakeMediaFormat.opus("251", 150_000, 6_000_000).track("de-DE.10").lang("de (dubbed-auto)");
        FakeMediaFormat opusOriginal = FakeMediaFormat.opus("251", 140_000, 6_000_000).track("en.4").lang("en (original)");
        List<MediaFormat> adaptive = Arrays.asList(FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.vp9("271", 1440, 5_000_000, 300_000_000), opusDub, opusOriginal, aac);

        assertSame(opusOriginal, DownloadOptions.build(adaptive, null, true).get(0).audio);
    }

    @Test
    public void sameHeightKeepsTheHigherBitrateVariant() {
        FakeMediaFormat p60 = FakeMediaFormat.video("299", 1080, 4_000_000, 200_000_000).label("1080p60");
        List<MediaFormat> adaptive = Arrays.asList(
                FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000), p60, AAC);

        List<DownloadOption> options = DownloadOptions.build(adaptive, null);

        assertSame(p60, options.get(0).video);
        assertEquals("1080p60", options.get(0).qualityLabel);
    }

    @Test
    public void prefersTheOriginalAudioTrackOverDubsAndDrc() {
        FakeMediaFormat dubbed = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("es-ES.10");
        FakeMediaFormat original = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.4");
        FakeMediaFormat drc = FakeMediaFormat.audio("140", 200_000, 5_000_000).track("en.4").drc();

        assertSame(original, DownloadOptions.pickAudio(Arrays.asList(dubbed, drc, original)));
        assertSame(dubbed, DownloadOptions.pickAudio(Collections.singletonList(dubbed)));
        assertNull(DownloadOptions.pickAudio(Collections.singletonList(FakeMediaFormat.opus("251", 1, 1))));
    }

    /** Issue #29: every variant is itag 140; the URL xtags (acont=) name the original. */
    @Test
    public void picksTheXtagsOriginalAmongSameItagDubs() {
        FakeMediaFormat autoDub = FakeMediaFormat.audio("140", 130_000, 5_000_000).track("de-DE.10").lang("de (dubbed-auto)");
        FakeMediaFormat dub = FakeMediaFormat.audio("140", 131_000, 5_000_000).track("es-US.3").lang("es‐us (dubbed)");
        FakeMediaFormat original = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.4").lang("en (original)");
        FakeMediaFormat originalDrc = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.4").lang("en (original)").drc();
        List<MediaFormat> formats = Arrays.asList(autoDub, dub, originalDrc, original);

        assertSame(original, DownloadOptions.pickAudio(formats));
        assertSame(original, DownloadOptions.pickAudio(formats, "140", null));
        assertSame(original, DownloadOptions.build(formats, null).get(0).audio);
        assertEquals("en (original)|en.4", DownloadOptions.audioTrackKey(original));
    }

    /** A dub's id may carry .4 too: an explicit acont tag outranks the id heuristic. */
    @Test
    public void xtagsVariantOutranksTheTrackIdHeuristic() {
        FakeMediaFormat dubWithFour = FakeMediaFormat.audio("140", 140_000, 5_000_000).track("fr.4").lang("fr (dubbed-auto)");
        FakeMediaFormat original = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.3").lang("en (original)");

        assertSame(original, DownloadOptions.pickAudio(Arrays.asList(dubWithFour, original)));
    }

    /** The re-resolve after a refused link keeps the item's language, not the first itag hit. */
    @Test
    public void reResolveKeepsTheChosenTrackAndFallsBackToTheOriginal() {
        FakeMediaFormat dub = FakeMediaFormat.audio("140", 131_000, 5_000_000).track("es-US.3").lang("es‐us (dubbed)");
        FakeMediaFormat original = FakeMediaFormat.audio("140", 129_000, 5_000_000).track("en.4").lang("en (original)");
        FakeMediaFormat opus = FakeMediaFormat.opus("251", 160_000, 5_000_000).track("en.4").lang("en (original)");
        List<MediaFormat> formats = Arrays.asList(dub, opus, original);

        assertSame(dub, DownloadOptions.pickAudio(formats, "140", DownloadOptions.audioTrackKey(dub)));
        assertSame(original, DownloadOptions.pickAudio(formats, "140", DownloadOptions.audioTrackKey(original)));
        // Another client renumbered the track id: the language tag still matches.
        assertSame(dub, DownloadOptions.pickAudio(formats, "140", "es‐us (dubbed)|es-US.9"));
        // The wanted track is gone (or the item predates the field): the original, never a dub.
        assertSame(original, DownloadOptions.pickAudio(formats, "140", "pt (dubbed)|pt.3"));
        assertSame(original, DownloadOptions.pickAudio(formats, "140", null));
        assertNull(DownloadOptions.pickAudio(formats, "139", null));
    }

    @Test
    public void singleUntaggedAudioStillResolves() {
        assertEquals(DownloadOptions.UNTAGGED_TRACK, DownloadOptions.audioTrackKey(AAC));
        assertSame(AAC, DownloadOptions.pickAudio(Collections.singletonList(AAC), "140", null));
        assertSame(AAC, DownloadOptions.pickAudio(Collections.singletonList(AAC), "140", DownloadOptions.UNTAGGED_TRACK));
    }

    /** An item saved before the track was recorded may hold a dub's bytes: never resume it. */
    @Test
    public void oldItemWithAPartFileRestartsTheAudioPart() {
        String original = "en (original)|en.4";
        assertTrue(DownloadOptions.mustRestartAudioPart(null, original, 3_000_000, 5_000_000));
        // Sol's repro: a 6 MB dub prefix against a 5 MB original would skip the fetch entirely.
        assertTrue(DownloadOptions.mustRestartAudioPart(null, original, 6_000_000, 5_000_000));
        // Nothing kept, nothing to reset.
        assertFalse(DownloadOptions.mustRestartAudioPart(null, original, 0, 5_000_000));
    }

    @Test
    public void sameVariantKeepsTheResume() {
        String original = "en (original)|en.4";
        assertFalse(DownloadOptions.mustRestartAudioPart(original, original, 3_000_000, 5_000_000));
        assertFalse(DownloadOptions.mustRestartAudioPart(original, original, 5_000_000, 5_000_000));
        assertFalse(DownloadOptions.mustRestartAudioPart(DownloadOptions.UNTAGGED_TRACK,
                DownloadOptions.UNTAGGED_TRACK, 3_000_000, -1));
        // Same track, but the part outgrew the stream: it cannot be a prefix of it.
        assertTrue(DownloadOptions.mustRestartAudioPart(original, original, 6_000_000, 5_000_000));
    }

    @Test
    public void changedVariantRestartsTheAudioPart() {
        assertTrue(DownloadOptions.mustRestartAudioPart("pt (dubbed)|pt.3", "en (original)|en.4", 3_000_000, 5_000_000));
        assertTrue(DownloadOptions.mustRestartAudioPart("en (original)|en.4", "en (original)|en.9", 3_000_000, 5_000_000));
    }

    @Rule
    public TemporaryFolder mTmp = new TemporaryFolder();

    private File audioPart(int bytes) throws IOException {
        File part = new File(mTmp.getRoot(), "item.audio");
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(new byte[bytes]);
        }
        return part;
    }

    /** The identity beside the part, not the async registry, decides the resume. */
    @Test
    public void sidecarMatchingTheResolvedTrackResumes() throws IOException {
        String original = "en (original)|en.4";
        File part = audioPart(300);
        DownloadOptions.writeAudioPartTrack(part, original);
        assertEquals(original, DownloadOptions.readAudioPartTrack(part));
        assertFalse(DownloadOptions.mustRestartAudioPart(part, original, 500));
    }

    /** Stored A fell back to B, B's bytes landed, the registry still says A: the sidecar says B. */
    @Test
    public void sidecarNamingAnotherTrackResets() throws IOException {
        File part = audioPart(300);
        DownloadOptions.writeAudioPartTrack(part, "en (original)|en.4");
        assertTrue(DownloadOptions.mustRestartAudioPart(part, "pt (dubbed)|pt.3", 500));
    }

    /** A 1.15.0 part has no sidecar: unknown bytes, never resumed. */
    @Test
    public void missingSidecarResets() throws IOException {
        File part = audioPart(300);
        assertNull(DownloadOptions.readAudioPartTrack(part));
        assertTrue(DownloadOptions.mustRestartAudioPart(part, "en (original)|en.4", 500));
        // No part at all: nothing to reset.
        assertFalse(DownloadOptions.mustRestartAudioPart(new File(mTmp.getRoot(), "none.audio"),
                "en (original)|en.4", 500));
    }

    @Test
    public void sidecarMatchingButPartLongerThanTheStreamResets() throws IOException {
        String original = "en (original)|en.4";
        File part = audioPart(600);
        DownloadOptions.writeAudioPartTrack(part, original);
        assertTrue(DownloadOptions.mustRestartAudioPart(part, original, 500));
    }

    @Test
    public void writingNullClearsTheSidecar() throws IOException {
        File part = audioPart(300);
        DownloadOptions.writeAudioPartTrack(part, "en (original)|en.4");
        DownloadOptions.writeAudioPartTrack(part, null);
        assertFalse(DownloadOptions.audioIdFile(part).exists());
    }

    @Test
    public void videoPartRestartsOnlyWhenLongerThanTheStream() {
        assertFalse(DownloadOptions.mustRestartPart(0, 100));
        assertFalse(DownloadOptions.mustRestartPart(50, 100));
        assertFalse(DownloadOptions.mustRestartPart(50, -1));
        assertTrue(DownloadOptions.mustRestartPart(150, 100));
    }

    @Test
    public void fallsBackToProgressiveStreamsWhenNoSeparateAvcTrack() {
        List<MediaFormat> adaptive = Arrays.asList(FakeMediaFormat.vp9("248", 1080, 2_000_000, 1), AAC);
        List<MediaFormat> progressive = Arrays.asList(
                FakeMediaFormat.video("18", 360, 500_000, 30_000_000),
                FakeMediaFormat.video("22", 720, 1_500_000, 90_000_000));

        List<DownloadOption> options = DownloadOptions.build(adaptive, progressive);

        assertEquals(3, options.size());
        assertTrue(options.get(0).isProgressive());
        assertEquals(720, options.get(0).height);
        assertEquals(90_000_000L, options.get(0).totalBytes);
        assertTrue(options.get(2).isAudioOnly());
    }

    @Test
    public void unknownLengthMakesTheTotalUnknown() {
        List<MediaFormat> adaptive = Arrays.asList(
                FakeMediaFormat.video("137", 1080, 2_500_000, -1), AAC);

        assertEquals(-1, DownloadOptions.build(adaptive, null).get(0).totalBytes);
    }

    @Test
    public void nothingUsableGivesNoOptions() {
        assertTrue(DownloadOptions.build(null, null).isEmpty());
        assertTrue(DownloadOptions.build(Collections.singletonList(FakeMediaFormat.vp9("248", 1080, 1, 1)), null).isEmpty());
    }

    @Test
    public void formatsBytesLikeTheFileManager() {
        assertEquals("", DownloadOptions.formatBytes(-1));
        assertEquals("512 B", DownloadOptions.formatBytes(512));
        assertEquals("4.2 MB", DownloadOptions.formatBytes(4_200_000));
        assertEquals("245 MB", DownloadOptions.formatBytes(245_000_000));
        assertEquals("1.3 GB", DownloadOptions.formatBytes(1_300_000_000));
    }

    @Test
    public void formatsDurationLikeTheCardBadge() {
        assertEquals("0:07", DownloadOptions.formatDuration(7_400));
        assertEquals("12:34", DownloadOptions.formatDuration(754_000));
        assertEquals("1:02:03", DownloadOptions.formatDuration(3_723_000));
    }

    @Test
    public void fileNamesAreSafeAndBounded() {
        assertEquals("Why not A talk about C C++ (part 1).mp4",
                DownloadOptions.fileNameFor("Why not? A talk about C/C++ (part 1)", "abc", "mp4"));
        assertEquals("abc.m4a", DownloadOptions.fileNameFor("   ", "abc", "m4a"));
        assertEquals("abc.mp4", DownloadOptions.fileNameFor(null, "abc", "mp4"));
        String longTitle = new String(new char[300]).replace('\0', 'x');
        assertEquals(120 + ".mp4".length(), DownloadOptions.fileNameFor(longTitle, "abc", "mp4").length());
        assertFalse(DownloadOptions.fileNameFor("a\tb\nc:d|e", "abc", "mp4").matches(".*[\\t\\n:|].*"));
    }

    @Test
    public void defaultQualityFallsToTheNextRungDownAndSaysSo() {
        List<MediaFormat> adaptive = Arrays.asList(
                FakeMediaFormat.video("137", 1080, 2_500_000, 120_000_000),
                FakeMediaFormat.video("135", 480, 800_000, 40_000_000),
                AAC);
        List<DownloadOption> options = DownloadOptions.build(adaptive, null);

        DownloadOption exact = DownloadOptions.pickAtOrBelow(options, 1080);
        assertEquals("1080p", exact.qualityLabel);
        assertFalse(DownloadOptions.isFallback(exact, 1080));

        DownloadOption lower = DownloadOptions.pickAtOrBelow(options, 720);
        assertEquals("480p", lower.qualityLabel);
        assertTrue(DownloadOptions.isFallback(lower, 720));

        DownloadOption audio = DownloadOptions.pickAtOrBelow(options, DownloadOptions.QUALITY_AUDIO);
        assertTrue(audio.isAudioOnly());
        assertFalse(DownloadOptions.isFallback(audio, DownloadOptions.QUALITY_AUDIO));
        assertTrue(DownloadOptions.isFallback(exact, DownloadOptions.QUALITY_AUDIO));
    }

    @Test
    public void defaultQualityMatchesByLabelSoVerticalAndHighFrameRateRungsCount() {
        FakeMediaFormat vertical = FakeMediaFormat.video("299", 1920, 4_000_000, 150_000_000).withQualityLabel("1080p60");
        List<DownloadOption> options = DownloadOptions.build(Arrays.<MediaFormat>asList(vertical, AAC), null);

        DownloadOption pick = DownloadOptions.pickAtOrBelow(options, 1080);
        assertSame(vertical, pick.video);
        assertFalse(DownloadOptions.isFallback(pick, 1080));
    }

    // NEWTUBE(playlist-download): one quality for a whole playlist.

    private static List<DownloadOption> rungs() {
        return DownloadOptions.build(Arrays.asList(
                FakeMediaFormat.video("134", 360, 400_000, 20_000_000),
                FakeMediaFormat.video("136", 720, 1_200_000, 60_000_000),
                FakeMediaFormat.video("135", 480, 800_000, 40_000_000),
                AAC), null);
    }

    @Test
    public void playlistQualityTakesTheRungWhenTheVideoHasIt() {
        assertEquals("720p", DownloadOptions.pickAtOrBelow(rungs(), 720).qualityLabel);
    }

    @Test
    public void playlistQualityFallsToTheHighestRungBelow() {
        assertEquals("720p", DownloadOptions.pickAtOrBelow(rungs(), 1080).qualityLabel);
        assertEquals("480p", DownloadOptions.pickAtOrBelow(rungs(), 600).qualityLabel);
    }

    @Test
    public void playlistQualityBelowEveryRungTakesTheLowest() {
        assertEquals("360p", DownloadOptions.pickAtOrBelow(rungs(), 144).qualityLabel);
    }

    @Test
    public void playlistAudioOnlyPicksTheAudioRowAndNothingElse() {
        assertTrue(DownloadOptions.pickAtOrBelow(rungs(), DownloadOptions.QUALITY_AUDIO).isAudioOnly());
        assertFalse(DownloadOptions.pickAtOrBelow(rungs(), 1080).isAudioOnly());
        assertNull(DownloadOptions.pickAtOrBelow(null, 720));
        assertNull(DownloadOptions.pickAtOrBelow(Collections.<DownloadOption>emptyList(), 720));
    }

    @Test
    public void playlistEstimateIsLengthTimesTypicalBitrate() {
        // 10 minutes at 720p (1900 kbit/s) = 600 s * 237,500 B/s.
        assertEquals(142_500_000L, DownloadOptions.estimateBytes(Collections.singletonList(600_000L), 720));
        assertEquals(0L, DownloadOptions.estimateBytes(Collections.<Long>emptyList(), 720));
    }

    @Test
    public void playlistEstimateCountsUnknownLengthsAsTheAverage() {
        long known = DownloadOptions.estimateBytes(Arrays.asList(300_000L, 900_000L, 600_000L), 360);
        long withUnknown = DownloadOptions.estimateBytes(Arrays.asList(300_000L, 900_000L, 0L), 360);
        assertEquals(known, withUnknown);
        // None known: 10 minutes each.
        assertEquals(DownloadOptions.estimateBytes(Arrays.asList(600_000L, 600_000L), 480),
                DownloadOptions.estimateBytes(Arrays.asList(0L, -1L), 480));
    }

    @Test
    public void playlistFolderNameDropsWhatFileSystemsRefuse() {
        assertEquals("Lo-fi beats 2024", DownloadOptions.folderNameFor("Lo-fi: beats / 2024", "PL1"));
        assertEquals("PL1", DownloadOptions.folderNameFor("  ...  ", "PL1"));
        assertEquals("PL1", DownloadOptions.folderNameFor(null, "PL1"));
        assertEquals("Mix", DownloadOptions.folderNameFor(".Mix.", "PL1"));
    }
}
