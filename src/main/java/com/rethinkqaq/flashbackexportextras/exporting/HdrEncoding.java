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

import com.rethinkqaq.flashbackexportextras.exporting.RateControl.Mode;
import com.rethinkqaq.flashbackexportextras.exporting.RateControl.Scale;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Maps the encoder picked in Flashback onto external FFmpeg commands for
 * HDR (PQ) and S-Log3 video. Free of Minecraft and Flashback types.
 *
 * @param bits          bits per channel: 10 or 12, or 14 and 16 for lossless FFV1
 * @param masteringPeak peak brightness in nits to store as HDR10 metadata, or 0 for none
 * @param audioChannels 0 when the export has no audio
 */
public record HdrEncoding(String encoder, int bits, boolean slog3, String preset, RateControl rate,
                          int masteringPeak, int audioChannels, String audioCodec) {

    public static final int AUDIO_RATE = 48_000;

    /** Below this, video cannot carry HDR. */
    public static final int MIN_BITS = 10;
    /** No encoder offered by Flashback goes past 12 bits. Deeper video is always FFV1. */
    private static final int LOSSLESS_BITS = 14;

    private static final Set<Mode> ALL = EnumSet.allOf(Mode.class);
    private static final Set<Mode> LOSSY = EnumSet.complementOf(EnumSet.of(Mode.LOSSLESS));

    // Levels come from encoding 1080p60 PQ footage of a voxel scene at the medium preset, and
    // matching the VMAF and XPSNR that NVENC HEVC reaches at QP 14, 18, 22 and 26.
    private static Scale crf(int best, int worst, int... levels) { return new Scale(best, worst, true, levels); }
    /** For hardware that was not available to measure. */
    private static Scale guess(int best, int worst, int... levels) { return new Scale(best, worst, false, levels); }

    /** Encoders able to carry BT.2020 video at 10 bits or more, with the controls each one honours. */
    public enum Family {
        X265("H.265 (libx265)", 12, true, ALL, crf(0, 51, 7, 12, 16, 20)),
        X264("H.264 (libx264)", 10, true, ALL, crf(0, 51, 11, 15, 19, 23)),
        // Both AV1 encoders have a lossless switch, but their output is not bit-exact at 10 bits.
        SVT_AV1("AV1 (libsvtav1)", 10, true, LOSSY, crf(1, 63, 9, 15, 24, 32)),
        // libaom misses the target by half or double in VBR, and the limit by half in CQVBR.
        AOM_AV1("AV1 (libaom)", 12, true, EnumSet.of(Mode.CBR, Mode.CQP), crf(0, 63, 10, 15, 23, 31), null),
        VP9("VP9 (libvpx)", 12, true, ALL, crf(0, 63, 13, 20, 29, 37)),
        NVENC_HEVC("H.265 (NVENC)", 10, true, ALL, crf(0, 51, 14, 18, 22, 26), crf(1, 51, 14, 19, 24, 29)),
        NVENC_AV1("AV1 (NVENC)", 10, true, LOSSY, guess(0, 255, 30, 45, 75, 110), guess(1, 63, 10, 15, 23, 31)),
        AMF_HEVC("H.265 (AMF)", 10, false, LOSSY, guess(0, 51, 14, 18, 22, 26), guess(51, 1, 38, 33, 28, 23)),
        AMF_AV1("AV1 (AMF)", 10, false, LOSSY, guess(0, 255, 30, 45, 75, 110), guess(51, 1, 38, 33, 28, 23)),
        VIDEOTOOLBOX("H.265 (VideoToolbox)", 10, false, EnumSet.of(Mode.VBR), null),
        PRORES("ProRes 4444", 10, false, EnumSet.of(Mode.CBR), null),
        FFV1("FFV1", 16, false, EnumSet.of(Mode.LOSSLESS), null);

        public final String label;
        public final int maxBits;
        public final boolean preset;
        public final Set<Mode> modes;
        private final Scale constant, target;

        /** Encoders with one quality scale use it with and without a bitrate limit. */
        Family(String label, int maxBits, boolean preset, Set<Mode> modes, Scale scale) {
            this(label, maxBits, preset, modes, scale, scale);
        }

        Family(String label, int maxBits, boolean preset, Set<Mode> modes, Scale constant, Scale target) {
            this.label = label;
            this.maxBits = maxBits;
            this.preset = preset;
            this.modes = modes;
            this.constant = constant;
            this.target = target;
        }

        /** Null when the mode has no quality value. */
        public Scale scale(Mode mode) {
            return mode == Mode.CQP ? constant : mode == Mode.CQVBR ? target : null;
        }

        public Mode defaultMode() { return modes.contains(Mode.CQP) ? Mode.CQP : modes.iterator().next(); }

        /** Constant quality is a rate factor in software and a fixed quantizer in hardware. */
        public boolean usesCrf() {
            return switch (this) {
                case X265, X264, SVT_AV1, AOM_AV1, VP9 -> true;
                default -> false;
            };
        }

        /** Encoders refuse to start above their limit. */
        public int maxMbps() {
            return switch (this) {
                case SVT_AV1 -> 100;
                // 8K ProRes 4444 at high frame rates.
                case PRORES -> 10_000;
                // The top HEVC level. NVENC enforces it.
                default -> 800;
            };
        }

        /** SVT-AV1 rejects a ceiling next to a target bitrate. VideoToolbox only takes a target. */
        public boolean limitsVbr() { return this != SVT_AV1 && this != VIDEOTOOLBOX; }

        /** Returns null when the encoder cannot produce HDR video here. */
        public static Family of(String encoder) {
            if (encoder == null) return null;
            return switch (encoder.trim().toLowerCase(Locale.ROOT)) {
                // Flashback's bundled FFmpeg often lacks x264 and x265, and lists these 8-bit
                // software encoders instead. Treat them as a request for software encoding.
                case "libx265", "libkvazaar" -> X265;
                case "libx264", "libopenh264" -> X264;
                case "libsvtav1", "librav1e" -> SVT_AV1;
                case "libaom-av1" -> AOM_AV1;
                case "libvpx-vp9" -> VP9;
                case "hevc_nvenc" -> NVENC_HEVC;
                case "av1_nvenc" -> NVENC_AV1;
                case "hevc_amf" -> AMF_HEVC;
                case "av1_amf" -> AMF_AV1;
                case "hevc_videotoolbox" -> VIDEOTOOLBOX;
                case "prores", "prores_aw", "prores_ks" -> PRORES;
                case "ffv1" -> FFV1;
                // H.264 hardware is 8-bit. QSV and VAAPI need device setup.
                default -> null;
            };
        }

        public String pixelFormat(int bits) {
            return switch (this) {
                // RGB keeps the captured samples exactly, and avoids FFV1's missing range flag.
                case FFV1 -> "gbrp" + bits + "le";
                case PRORES -> "yuv444p10le";
                case NVENC_HEVC, NVENC_AV1, AMF_HEVC, AMF_AV1, VIDEOTOOLBOX -> "p010le";
                default -> "yuv420p" + bits + "le";
            };
        }
    }

    public HdrEncoding {
        encoder = resolve(encoder, bits);
        Family family = Family.of(encoder);
        if (family == null || bits < MIN_BITS || bits > family.maxBits || bits % 2 != 0)
            throw new IllegalArgumentException("Encoder " + encoder + " cannot write " + bits + "-bit HDR video");
        if (rate == null || !family.modes.contains(rate.mode()))
            throw new IllegalArgumentException("Encoder " + encoder + " has no such rate control: " + rate);
        audioChannels = Math.max(0, audioChannels);
    }

    public Family family() { return Family.of(encoder); }

    public static boolean isLossless(int bits) { return bits >= LOSSLESS_BITS; }

    /** The external encoder that will run for a Flashback selection, or null if there is none. */
    public static String resolve(String encoder, int bits) {
        if (isLossless(bits)) return "ffv1";
        Family family = Family.of(encoder);
        if (family == null) return null;
        return switch (family) {
            case X265 -> "libx265";
            case X264 -> "libx264";
            // SVT-AV1 stops at 10 bits.
            case SVT_AV1 -> bits > family.maxBits ? "libaom-av1" : "libsvtav1";
            // Only prores_ks offers rate control. The other ProRes encoders ignore any requested rate.
            case PRORES -> "prores_ks";
            default -> encoder.trim().toLowerCase(Locale.ROOT);
        };
    }

    /** Whether FFmpeg can store this encoder's HDR output in a file with this extension. */
    public static boolean fits(String encoder, String extension) {
        Family family = Family.of(encoder);
        return switch (extension) {
            case "mkv" -> true;
            // No color description, and HEVC is written with an unreadable tag.
            case "avi" -> false;
            case "mov" -> switch (family) {
                case SVT_AV1, AOM_AV1, VP9, NVENC_AV1, FFV1 -> false;
                default -> !encoder.startsWith("av1");
            };
            default -> family != Family.FFV1;
        };
    }

    /** Encode raw RGBA64 frames from standard input into a silent video file. */
    public List<String> videoCommand(Path output, int width, int height, double fps) {
        Family family = family();
        // ProRes has no range flag, so decoders always assume video levels.
        String range = family == Family.PRORES ? "tv" : "pc";
        String format = family.pixelFormat(bits);
        boolean rgb = family == Family.FFV1;
        // H.273 has no S-Log3 code point. Sony's own files leave the transfer unspecified too.
        String transfer = slog3 ? "" : ":color_trc=smpte2084";

        var args = new ArrayList<>(List.of("ffmpeg", "-hide_banner", "-loglevel", "warning", "-nostats", "-y",
                "-f", "rawvideo", "-pixel_format", "rgba64le", "-video_size", width + "x" + height,
                "-framerate", Double.toString(fps)));
        // The display HDR10 players should assume. Frames never exceed the peak. Average light is unknown.
        if (masteringPeak > 0) add(args, "-mastering_display:v",
                "G(8500,39850)B(6550,2300)R(35400,14600)WP(15635,16450)L(" + masteringPeak * 10_000L + ",1)",
                "-content_light:v", masteringPeak + ",0");
        args.addAll(List.of("-i", "pipe:0",
                // Tag the frames themselves. Several encoders drop output-side color flags.
                "-vf", (rgb ? "" : "scale=out_color_matrix=bt2020:out_range=" + range + ",") + "format=" + format
                        + ",setparams=range=" + range + ":color_primaries=bt2020:colorspace="
                        + (rgb ? "gbr" : "bt2020nc") + transfer,
                "-c:v", encoder));
        switch (family) {
            case X265 -> add(args, "-preset", preset, "-x265-params", "repeat-headers=1"
                    + (slog3 || bits != 10 ? "" : ":hdr-opt=1") + (rate.mode() == Mode.LOSSLESS ? ":lossless=1" : ""));
            case X264 -> add(args, "-preset", preset);
            // Real constant bitrate needs the low-delay structure.
            case SVT_AV1 -> {
                add(args, "-preset", svtPreset());
                if (rate.mode() == Mode.CBR) add(args, "-svtav1-params", "rc=2:pred-struct=1");
                // The default tolerates 50% above the maximum.
                if (rate.mode() == Mode.CQVBR) add(args, "-svtav1-params", "mbr-overshoot-pct=0");
            }
            case AOM_AV1 -> {
                add(args, "-cpu-used", aomSpeed(), "-row-mt", 1);
                // Tiles let libaom use more threads, but must be larger than a superblock.
                if (width >= 1280 && height >= 720) add(args, "-tile-columns", 1, "-tile-rows", 1);
            }
            case VP9 -> add(args, "-deadline", "good", "-cpu-used", vp9Speed(), "-row-mt", 1, "-tile-columns", 2);
            case NVENC_HEVC, NVENC_AV1 -> add(args, "-preset", nvencPreset(),
                    "-tune", rate.mode() == Mode.LOSSLESS ? "lossless" : "hq");
            // Intra-only and sliced, so editors can seek and FFmpeg can use several threads.
            case FFV1 -> add(args, "-level", 3, "-g", 1, "-slices", 16, "-slicecrc", 1);
            case PRORES -> add(args, "-profile:v", "4444", "-vendor", "apl0");
            default -> {}
        }
        switch (rate.mode()) {
            case CBR -> constantBitrate(args, family, width, height, fps);
            case VBR -> {
                if (family.name().startsWith("NVENC")) add(args, "-rc", "vbr");
                if (family.name().startsWith("AMF")) add(args, "-rc", "vbr_peak");
                add(args, "-b:v", rate.bitrate() + "M");
                if (family.limitsVbr()) limit(args, rate.maxBitrate());
            }
            case CQP -> constantQuality(args, family);
            case CQVBR -> targetQuality(args, family);
            case LOSSLESS -> {
                if (family == Family.X264) add(args, "-qp", 0);
                if (family == Family.VP9) add(args, "-lossless", 1);
                if (family == Family.NVENC_HEVC) add(args, "-rc", "constqp", "-qp", 0);
            }
        }
        add(args, "-color_primaries", "bt2020", "-colorspace", rgb ? "rgb" : "bt2020nc", "-color_range", range);
        if (!slog3) add(args, "-color_trc", "smpte2084");
        addContainerFlags(args, output);
        args.add(output.toAbsolutePath().toString());
        return args;
    }

    /** Copy the encoded video and add the recorded PCM samples as a compressed track. */
    public List<String> muxCommand(Path video, Path pcm, Path output, String audioEncoder) {
        var args = new ArrayList<>(List.of("ffmpeg", "-hide_banner", "-loglevel", "warning", "-nostats", "-y",
                "-i", video.toAbsolutePath().toString(),
                "-f", "f32le", "-ar", Integer.toString(AUDIO_RATE), "-ac", Integer.toString(audioChannels),
                "-i", pcm.toAbsolutePath().toString(),
                "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", audioEncoder,
                // Vorbis rejects 256k for a single channel.
                "-b:a", audioChannels * 128 + "k"));
        addContainerFlags(args, output);
        args.add(output.toAbsolutePath().toString());
        return args;
    }

    public String audioEncoder() {
        return switch (audioCodec == null ? "" : audioCodec.toUpperCase(Locale.ROOT)) {
            case "MP3" -> "libmp3lame";
            case "OPUS" -> "libopus";
            case "VORBIS" -> "libvorbis";
            default -> "aac";
        };
    }

    private void addContainerFlags(List<String> args, Path output) {
        String name = output.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".mp4") && !name.endsWith(".mov")) return;
        // Apple players only open HEVC with the hvc1 tag. The color atom is optional in older FFmpeg.
        if (encoder.equals("libx265") || encoder.startsWith("hevc_")) add(args, "-tag:v", "hvc1");
        add(args, "-movflags", "+write_colr");
    }

    /** A one second buffer, so the limit holds from second to second. */
    private static void limit(List<String> args, int mbps) {
        add(args, "-maxrate", mbps + "M", "-bufsize", mbps + "M");
    }

    private void constantBitrate(List<String> args, Family family, int width, int height, double fps) {
        if (family == Family.PRORES) {
            // -b:v has no effect on ProRes. Without an explicit rate, use Apple's 4444 target.
            if (rate.bitrate() > 0) add(args, "-bits_per_mb", bitsPerMacroblock(width, height, fps));
            return;
        }
        if (family.name().startsWith("NVENC") || family.name().startsWith("AMF")) add(args, "-rc", "cbr");
        add(args, "-b:v", rate.bitrate() + "M");
        if (family == Family.SVT_AV1) return;
        if (family == Family.AOM_AV1 || family == Family.VP9) add(args, "-minrate", rate.bitrate() + "M");
        // With frame reordering, libaom overshoots to twice the rate.
        if (family == Family.AOM_AV1) add(args, "-lag-in-frames", 0);
        limit(args, rate.bitrate());
    }

    private void constantQuality(List<String> args, Family family) {
        int quality = rate.quality();
        switch (family) {
            case NVENC_HEVC, NVENC_AV1 -> add(args, "-rc", "constqp", "-qp", quality);
            case AMF_HEVC -> add(args, "-rc", "cqp", "-qp_i", quality, "-qp_p", quality);
            case AMF_AV1 -> add(args, "-rc", "cqp", "-qp_i", quality, "-qp_p", quality, "-qp_b", quality);
            // Without a zero bitrate, libaom and libvpx treat the quality as a mere lower bound.
            case AOM_AV1, VP9 -> add(args, "-crf", quality, "-b:v", 0);
            default -> add(args, "-crf", quality);
        }
    }

    private void targetQuality(List<String> args, Family family) {
        int quality = rate.quality();
        switch (family) {
            // Always pass a maximum. Without one the driver applies a low default limit, which makes
            // every -cq below about 24 come out the same.
            case NVENC_HEVC, NVENC_AV1 -> add(args, "-rc", "vbr", "-cq", quality, "-b:v", 0);
            case AMF_HEVC, AMF_AV1 -> add(args, "-rc", "qvbr", "-qvbr_quality_level", quality,
                    "-b:v", rate.maxBitrate() + "M");
            // libvpx reads the target bitrate as the ceiling of its constrained quality mode.
            case VP9 -> add(args, "-crf", quality, "-b:v", rate.maxBitrate() + "M");
            default -> add(args, "-crf", quality);
        }
        limit(args, rate.maxBitrate());
    }

    private long bitsPerMacroblock(int width, int height, double fps) {
        double blocks = Math.ceil(width / 16.0) * Math.ceil(height / 16.0);
        return Math.clamp(Math.round(rate.bitrate() * 1e6 / (fps * blocks)), 128, 8192);
    }

    private static void add(List<String> args, Object... values) {
        for (Object value : values) args.add(value.toString());
    }

    private int svtPreset() {
        return switch (preset) {
            case "ultrafast" -> 12; case "superfast" -> 11; case "veryfast" -> 10;
            case "faster" -> 9; case "fast" -> 8; case "slow" -> 5; case "slower" -> 4; case "veryslow" -> 2;
            default -> 7;
        };
    }

    private String nvencPreset() {
        return switch (preset) {
            case "ultrafast" -> "p1"; case "superfast" -> "p2"; case "veryfast", "faster" -> "p3";
            case "slow" -> "p5"; case "slower" -> "p6"; case "veryslow" -> "p7";
            default -> "p4";
        };
    }

    private int aomSpeed() {
        return switch (preset) {
            case "ultrafast", "superfast" -> 8; case "veryfast" -> 7; case "faster", "fast" -> 6;
            case "slow" -> 4; case "slower" -> 3; case "veryslow" -> 2;
            default -> 5;
        };
    }

    private int vp9Speed() {
        return switch (preset) {
            case "ultrafast", "superfast" -> 5; case "veryfast", "faster" -> 4;
            case "slow" -> 2; case "slower", "veryslow" -> 1;
            default -> 3;
        };
    }
}
