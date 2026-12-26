/*
 * Flashback Export Extras
 * Copyright (C) RethinkQAQ
 *
 * This file is part of Flashback Export Extras.
 *
 * Flashback Export Extras is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * Flashback Export Extras is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser
 * General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License along
 * with Flashback Export Extras. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 */
package com.rethinkqaq.flashbackexportextras.exporting;

import com.rethinkqaq.flashbackexportextras.exporting.HdrEncoding.Family;
import com.rethinkqaq.flashbackexportextras.exporting.RateControl.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class HdrVideoOutputTest {
    private static final int WIDTH = 64, HEIGHT = 32, FRAMES = 12;
    @TempDir Path dir;

    private static HdrEncoding encoding(String encoder, boolean slog3, int channels, String audio) {
        return encoding(encoder, 10, slog3, channels, audio);
    }

    /** Default rate control of whichever encoder ends up running. */
    private static HdrEncoding encoding(String encoder, int bits, boolean slog3, int channels, String audio) {
        var family = Family.of(HdrEncoding.resolve(encoder, bits));
        return new HdrEncoding(encoder, bits, slog3, "ultrafast",
                family == null ? null : new RateControl.Settings().resolve(family), 0, channels, audio);
    }

    private static List<String> command(String encoder, Mode mode, int quality, int bitrate, int max, String file) {
        return new HdrEncoding(encoder, 10, false, "ultrafast", new RateControl(mode, quality, bitrate, max), 0, 0, null)
                .videoCommand(Path.of(file), 1920, 1080, 30);
    }

    private static String option(List<String> args, String name) {
        int index = args.indexOf(name);
        return index < 0 ? null : args.get(index + 1);
    }

    @Test void onlyTenBitEncodersAreAccepted() {
        for (String rejected : new String[]{null, "", "h264_nvenc", "h264_amf", "h264_videotoolbox", "hevc_qsv",
                "hevc_vaapi", "gif", "png", "qtrle"}) {
            assertNull(Family.of(rejected));
            assertThrows(IllegalArgumentException.class, () -> encoding(rejected, false, 0, null));
        }
        // Flashback lists plain "prores" first.
        for (String prores : new String[]{"prores", "prores_aw", "prores_ks"})
            assertEquals("prores_ks", encoding(prores, false, 0, null).encoder());
    }

    @Test void bitDepthDecidesTheEncoder() {
        for (String tenBitOnly : new String[]{"libx264", "libopenh264", "hevc_nvenc", "av1_nvenc", "hevc_amf",
                "hevc_videotoolbox", "prores"}) {
            assertThrows(IllegalArgumentException.class, () -> encoding(tenBitOnly, 12, false, 0, null));
        }
        for (String deep : new String[]{"libx265", "libvpx-vp9", "libaom-av1"}) {
            var args = encoding(deep, 12, false, 0, null).videoCommand(Path.of("a.mkv"), 64, 64, 30);
            assertTrue(option(args, "-vf").contains("yuv420p12le"));
            assertFalse(String.join(" ", args).contains("hdr-opt"));
        }
        assertThrows(IllegalArgumentException.class, () -> encoding("libx265", 8, false, 0, null));
        // Software choices from Flashback's bundled FFmpeg map to full-depth encoders.
        assertEquals("libx265", encoding("libkvazaar", 12, false, 0, null).encoder());
        assertEquals("libx264", encoding("libopenh264", 10, false, 0, null).encoder());
        assertEquals("libsvtav1", encoding("librav1e", 10, false, 0, null).encoder());
        assertEquals("libaom-av1", encoding("librav1e", 12, false, 0, null).encoder());
        // Flashback's choice does not matter past 12 bits.
        for (String any : new String[]{"h264_nvenc", "libx265", null})
            assertEquals("ffv1", encoding(any, 16, false, 0, null).encoder());
    }

    @Test void rateControlFollowsTheEncoder() {
        var x265 = command("libx265", Mode.CQP, 14, 50, 80, "demo.mp4");
        assertEquals("14", option(x265, "-crf"));
        assertNull(option(x265, "-b:v"));
        assertNull(option(x265, "-maxrate"));
        assertEquals("hvc1", option(x265, "-tag:v"));
        assertTrue(option(x265, "-vf").contains("smpte2084"));
        var capped = command("libx265", Mode.CQVBR, 14, 50, 80, "demo.mp4");
        assertEquals("14", option(capped, "-crf"));
        assertEquals("80M", option(capped, "-maxrate"));
        assertTrue(option(command("libx265", Mode.LOSSLESS, 0, 50, 80, "demo.mp4"), "-x265-params").contains("lossless=1"));

        var qp = command("hevc_nvenc", Mode.CQP, 6, 50, 80, "demo.mp4");
        assertEquals("constqp", option(qp, "-rc"));
        assertEquals("6", option(qp, "-qp"));
        var target = command("hevc_nvenc", Mode.CQVBR, 6, 50, 80, "demo.mp4");
        assertEquals("vbr", option(target, "-rc"));
        assertEquals("6", option(target, "-cq"));
        assertEquals("80M", option(target, "-maxrate"), "without a maximum the driver ignores low -cq values");
        var cbr = command("hevc_nvenc", Mode.CBR, 0, 50, 80, "demo.mp4");
        assertEquals("cbr", option(cbr, "-rc"));
        assertEquals("50M", option(cbr, "-b:v"));
        assertEquals("50M", option(cbr, "-maxrate"));

        // SVT-AV1 refuses to start with both a target and a maximum.
        assertNull(option(command("libsvtav1", Mode.VBR, 0, 50, 80, "demo.mp4"), "-maxrate"));
        assertEquals("80M", option(command("libvpx-vp9", Mode.CQVBR, 20, 50, 80, "demo.mp4"), "-b:v"));
        assertEquals("qvbr", option(command("hevc_amf", Mode.CQVBR, 40, 50, 80, "demo.mp4"), "-rc"));

        assertNull(option(command("prores", Mode.CBR, 0, 0, 80, "demo.mov"), "-bits_per_mb"));
        assertEquals("1348", option(command("prores", Mode.CBR, 0, 330, 80, "demo.mov"), "-bits_per_mb"));
        assertThrows(IllegalArgumentException.class, () -> command("libsvtav1", Mode.LOSSLESS, 0, 50, 80, "demo.mp4"));
    }

    @Test void displayMetadataIsAnInputOption() {
        var family = Family.X265;
        var args = new HdrEncoding("libx265", 10, false, "medium", new RateControl.Settings().resolve(family), 1000, 0, null)
                .videoCommand(Path.of("demo.mp4"), 8, 8, 60);
        assertTrue(option(args, "-mastering_display:v").endsWith("L(10000000,1)"));
        assertTrue(args.indexOf("-content_light:v") < args.indexOf("-i"));
        assertFalse(encoding("libx265", false, 0, null).videoCommand(Path.of("demo.mp4"), 8, 8, 60).contains("-content_light:v"));
    }

    @Test void savedRateControlIsSanitized() {
        for (Family family : Family.values()) {
            var settings = new RateControl.Settings();
            var defaults = settings.resolve(family);
            assertTrue(family.modes.contains(defaults.mode()), family.name());
            for (Mode mode : family.modes) {
                var scale = family.scale(mode);
                assertEquals(mode.usesQuality(), scale != null, family + " " + mode);
                if (scale == null) continue;
                for (int i = 0; i < scale.levels().length; i++) {
                    int level = scale.levels()[i];
                    assertEquals(level, scale.clamp(level), family.name());
                    if (i > 0) assertEquals(scale.higherIsBetter(), level < scale.levels()[i - 1], family.name());
                }
                assertEquals(RateControl.Scale.LEVELS.length, scale.levels().length);
            }
        }
        var settings = new RateControl.Settings();
        settings.mode = Mode.LOSSLESS;
        assertEquals(Mode.CQP, settings.resolve(Family.SVT_AV1).mode(), "a mode the encoder lacks falls back");
        settings.mode = Mode.VBR;
        settings.bitrate = 5000;
        settings.maxBitrate = -3;
        assertEquals(new RateControl(Mode.VBR, 0, 800, 800), settings.resolve(Family.X265));
    }

    /** Encoders reject bad option combinations only when they start. */
    @Test void everyModeRuns() throws Exception {
        Set<String> available = encoders();
        int ran = 0;
        for (String encoder : new String[]{"libx265", "libx264", "libsvtav1", "libaom-av1", "libvpx-vp9", "prores_ks", "hevc_nvenc"}) {
            var family = Family.of(encoder);
            if (!available.contains(encoder) || encoder.contains("nvenc") && !nvencWorks()) continue;
            for (Mode mode : family.modes) {
                // The highest accepted bitrate is the one most likely to be refused.
                var settings = new RateControl.Settings();
                settings.mode = mode;
                settings.bitrate = settings.maxBitrate = Integer.MAX_VALUE;
                Path output = dir.resolve(encoder + mode + ".mkv");
                var encoding = new HdrEncoding(encoder, 10, false, "ultrafast", settings.resolve(family), 0, 0, null);
                try (var writer = new HdrVideoOutput(encoding, output, 256, 144, 30, null)) {
                    var random = new java.util.Random(1);
                    for (int i = 0; i < 6; i++) {
                        byte[] noise = new byte[256 * 144 * 8];
                        random.nextBytes(noise);
                        writer.write(ByteBuffer.wrap(noise));
                    }
                    writer.finish();
                }
                String frames = run("ffprobe", "-v", "error", "-count_frames", "-show_entries", "stream=nb_read_frames",
                        "-of", "csv=p=0", output.toString()).strip();
                assertEquals("6", frames, encoder + " " + mode);
                Files.delete(output);
                ran++;
            }
        }
        assumeTrue(ran > 0, "No FFmpeg on this machine");
    }

    private static boolean nvencWorks() throws Exception {
        return new ProcessBuilder("ffmpeg", "-v", "quiet", "-f", "lavfi", "-i", "nullsrc=s=256x144:d=0.1", "-pix_fmt", "p010le",
                "-c:v", "hevc_nvenc", "-f", "null", "-").redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
    }

    @Test void impossibleContainersAreKnown() {
        for (String encoder : new String[]{"libvpx-vp9", "libsvtav1", "libaom-av1", "av1_nvenc", "av1_amf", "ffv1"})
            assertFalse(HdrEncoding.fits(encoder, "mov"), encoder);
        for (String encoder : new String[]{"libx265", "libx264", "hevc_amf", "prores_ks"})
            assertTrue(HdrEncoding.fits(encoder, "mov"), encoder);
        assertFalse(HdrEncoding.fits("libx265", "avi"));
        assertFalse(HdrEncoding.fits("ffv1", "mp4"));
        assertTrue(HdrEncoding.fits("ffv1", "mkv"));
    }

    @Test void failuresAreExplained() {
        assertFalse(ExportFailedException.isRecoverable(new IllegalStateException("bug", new NullPointerException())));
        var full = new RuntimeException(new ExportFailedException("Output worker failed", new IOException("No space left on device")));
        assertEquals("No space left on device", ExportFailedException.explain(full));
        assertEquals("AccessDeniedException: /locked", ExportFailedException.explain(
                new RuntimeException(new java.nio.file.AccessDeniedException("/locked"))));
    }

    @Test void pqCodesMatchTheStandard() {
        assertEquals(0.5081, LogColor.pq16(100) / 65535.0, 0.0002);
        assertEquals(0.5807, LogColor.pq16(203) / 65535.0, 0.0002);
        assertEquals(0.7518, LogColor.pq16(1000) / 65535.0, 0.0002);
        assertEquals(65535, LogColor.pq16(10000));
    }

    @Test void parsesEncoderListing() {
        var result = FfmpegProbe.parseEncoders("""
                Encoders:
                 V..... = Video
                 A..... = Audio
                 ------
                 V....D libx265              libx265 H.265 / HEVC (codec hevc)
                 VFS... prores_ks            Apple ProRes (iCodec Pro) (codec prores)
                 A....D aac                  AAC (Advanced Audio Coding)
                """);
        assertEquals(Set.of("libx265", "prores_ks", "aac"), result);
        assertTrue(FfmpegProbe.parseEncoders("").isEmpty());
        var formats = FfmpegProbe.parseFormats("Encoder libx264\n    Supported pixel formats: yuv420p nv12\n  options");
        assertEquals(Set.of("yuv420p", "nv12"), formats);
        var probe = new FfmpegProbe.Result(java.util.Map.of("libx264", formats, "aac", Set.of()), false);
        assertFalse(probe.writes("libx264", "yuv420p10le"));
        assertTrue(probe.writes("aac", "anything"));
    }

    @Test void reportsWhyFfmpegFailed() throws Exception {
        assumeTrue(encoders().contains("libx265"));
        Path output = dir.resolve("broken.nonsense");
        try (var writer = new HdrVideoOutput(encoding("libx265", false, 2, "AAC"), output, WIDTH, HEIGHT, 30,
                new PcmTrack(dir.resolve("broken.pcm")))) {
            var failure = assertThrows(IOException.class, () -> {
                for (int i = 0; i < FRAMES; i++) writer.write(greyFrame());
                writer.finish();
            });
            assertTrue(failure.getMessage().contains("nonsense"), failure.getMessage());
            // This is what the failure window shows after the worker and Flashback have wrapped it.
            var wrapped = new RuntimeException(new ExportFailedException("Output worker failed", failure));
            assertTrue(ExportFailedException.isRecoverable(wrapped));
            assertEquals(failure.getMessage(), ExportFailedException.explain(wrapped));
        }
        assertLeftovers(null);
    }

    @Test void abortLeavesNothingBehind() throws Exception {
        assumeTrue(encoders().contains("libx265"));
        var audio = new PcmTrack(dir.resolve("cancel.pcm"));
        audio.write(FloatBuffer.allocate(3200));
        audio.close();
        try (var writer = new HdrVideoOutput(encoding("libx265", false, 2, "AAC"), dir.resolve("cancel.mp4"),
                WIDTH, HEIGHT, 30, audio)) {
            writer.write(greyFrame());
            writer.abort();
            assertThrows(IOException.class, writer::finish);
        }
        assertLeftovers(null);
    }

    /** Runs every encoder this machine has, then decodes the result. Hardware encoders are optional. */
    @Test void encodedPixelsAndTagsSurvive() throws Exception {
        Set<String> available = encoders();
        record Case(String encoder, int bits, String extension, boolean slog3, int channels, String audio) {}
        int ran = 0;
        for (var test : List.of(
                new Case("libx265", 10, "mp4", false, 2, "AAC"), new Case("libx265", 10, "mkv", true, 1, "OPUS"),
                new Case("libx264", 10, "mp4", true, 1, "MP3"),
                // MOV has no Opus. The sound falls back to AAC.
                new Case("libx264", 10, "mov", false, 2, "OPUS"), new Case("libsvtav1", 10, "webm", false, 1, "VORBIS"),
                new Case("libvpx-vp9", 10, "webm", true, 0, null), new Case("libaom-av1", 10, "mp4", false, 0, null),
                new Case("prores", 10, "mov", false, 2, "AAC"), new Case("prores_ks", 10, "mov", true, 0, null),
                new Case("libx265", 12, "mp4", false, 0, null), new Case("libvpx-vp9", 12, "webm", false, 0, null),
                new Case("libaom-av1", 12, "mkv", true, 0, null), new Case("libx264", 14, "mkv", true, 1, "AAC"),
                new Case("h264_nvenc", 16, "mkv", false, 2, "OPUS"))) {
            String external = HdrEncoding.resolve(test.encoder, test.bits);
            if (!available.contains(external)) continue;
            Path output = dir.resolve(test.encoder + "." + test.extension);
            var encoding = encoding(test.encoder, test.bits, test.slog3, test.channels, test.audio);
            PcmTrack audio = test.channels == 0 ? null : new PcmTrack(dir.resolve("track.pcm"));
            try (var writer = new HdrVideoOutput(encoding, output, WIDTH, HEIGHT, 30, audio)) {
                for (int i = 0; i < FRAMES; i++) {
                    writer.write(greyFrame());
                    if (audio != null) audio.write(FloatBuffer.allocate(1600 * test.channels));
                }
                if (audio != null) audio.close();
                writer.finish();
            }
            assertLeftovers(output);
            String streams = run("ffprobe", "-v", "error", "-show_entries",
                    "stream=codec_type,pix_fmt,channels,color_range,color_space,color_transfer,color_primaries", "-of", "default=nw=1",
                    output.toString());
            assertTrue(streams.contains("color_primaries=bt2020"), test + "\n" + streams);
            boolean lossless = external.equals("ffv1");
            assertTrue(streams.contains(lossless ? "pix_fmt=gbrp" + test.bits + "le" : "color_space=bt2020nc"), test + "\n" + streams);
            // FFV1 stores RGB, which is always full range.
            if (!lossless) assertTrue(streams.contains("color_range=" + (external.startsWith("prores") ? "tv" : "pc")), test + "\n" + streams);
            if (test.bits == 12) assertTrue(streams.contains("pix_fmt=yuv420p12le"), test + "\n" + streams);
            assertEquals(!test.slog3, streams.contains("color_transfer=smpte2084"), test + "\n" + streams);
            assertEquals(test.channels > 0, streams.contains("channels=" + test.channels), test + "\n" + streams);

            Path raw = dir.resolve("decoded.rgb");
            run("ffmpeg", "-v", "error", "-y", "-i", output.toString(), "-frames:v", "1",
                    "-f", "rawvideo", "-pix_fmt", "rgb48le", raw.toString());
            var pixels = ByteBuffer.wrap(Files.readAllBytes(raw)).order(ByteOrder.LITTLE_ENDIAN);
            int middle = (HEIGHT / 2 * WIDTH + WIDTH / 2) * 6;
            for (int channel = 0; channel < 3; channel++) {
                double value = Short.toUnsignedInt(pixels.getShort(middle + channel * 2)) / 65535.0;
                assertEquals(LEVELS[channel], value, lossless ? 1.0 / (1 << test.bits) : 0.02, test + " channel " + channel);
            }
            Files.delete(raw);
            Files.delete(output);
            ran++;
        }
        assumeTrue(ran > 0, "No FFmpeg on this machine");
    }

    private static final double[] LEVELS = {0.75, 0.58, 0.20};

    private static ByteBuffer greyFrame() {
        var frame = ByteBuffer.allocate(WIDTH * HEIGHT * 8).order(ByteOrder.LITTLE_ENDIAN);
        while (frame.hasRemaining()) {
            for (double level : LEVELS) frame.putShort((short) Math.round(level * 65535));
            frame.putShort((short) 0xffff);
        }
        return frame.flip();
    }

    private void assertLeftovers(Path expected) throws IOException {
        try (var files = Files.list(dir)) {
            assertEquals(expected == null ? List.of() : List.of(expected), files.toList());
        }
    }

    private static Set<String> encoders() {
        try {
            return FfmpegProbe.parseEncoders(run("ffmpeg", "-hide_banner", "-encoders"));
        } catch (IOException | InterruptedException missing) {
            return Set.of();
        }
    }

    private static String run(String... command) throws IOException, InterruptedException {
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        process.getOutputStream().close();
        String text = new String(process.getInputStream().readAllBytes());
        assertEquals(0, process.waitFor(), text);
        return text;
    }
}
