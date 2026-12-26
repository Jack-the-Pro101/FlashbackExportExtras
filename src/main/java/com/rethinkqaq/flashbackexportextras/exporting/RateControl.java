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

/**
 * How an encoder spends its bits, resolved for one export.
 *
 * @param quality    value on the encoder's own scale, for {@link Mode#CQP} and {@link Mode#CQVBR}
 * @param bitrate    target in Mbps, for {@link Mode#CBR} and {@link Mode#VBR}
 * @param maxBitrate ceiling in Mbps, for {@link Mode#VBR} and {@link Mode#CQVBR}
 */
public record RateControl(Mode mode, int quality, int bitrate, int maxBitrate) {
    /** Names follow OBS. */
    public enum Mode {
        CBR, CQP, VBR,
        /** Target quality with a maximum bitrate. */
        CQVBR,
        LOSSLESS;

        public boolean usesQuality() { return this == CQP || this == CQVBR; }
        public boolean usesBitrate() { return this == CBR || this == VBR; }
        public boolean usesMaxBitrate() { return this == VBR || this == CQVBR; }
    }

    /**
     * The quality range of one encoder in one mode. Every encoder counts differently, so
     * {@code levels} lists the values that look alike across encoders, one per {@link #LEVELS}.
     *
     * @param measured false when the levels were derived from a related encoder
     */
    public record Scale(int best, int worst, boolean measured, int... levels) {
        public static final String[] LEVELS = {"near_lossless", "high", "medium", "small"};

        public int min() { return Math.min(best, worst); }
        public int max() { return Math.max(best, worst); }
        public boolean higherIsBetter() { return best > worst; }
        public int clamp(int value) { return Math.clamp(value, min(), max()); }
        /** The "high" level. */
        public int standard() { return levels[1]; }
    }

    /** Saved choices for one encoder. Unset values fall back to that encoder's defaults. */
    public static final class Settings {
        public Mode mode;
        public Integer constantQuality;
        public Integer targetQuality;
        public Integer bitrate;
        public Integer maxBitrate;

        public Mode mode(HdrEncoding.Family family) {
            return family.modes.contains(mode) ? mode : family.defaultMode();
        }

        public int quality(HdrEncoding.Family family, Mode mode) {
            Scale scale = family.scale(mode);
            Integer saved = mode == Mode.CQVBR ? targetQuality : constantQuality;
            return scale == null ? 0 : saved == null ? scale.standard() : scale.clamp(saved);
        }

        public void setQuality(Mode mode, int value) {
            if (mode == Mode.CQVBR) targetQuality = value;
            else constantQuality = value;
        }

        /** Mbps. ProRes accepts 0 for Apple's standard rate. */
        public int bitrate(HdrEncoding.Family family) {
            boolean prores = family == HdrEncoding.Family.PRORES;
            return bitrate == null ? prores ? 0 : 80 : Math.clamp(bitrate, prores ? 0 : 1, family.maxMbps());
        }

        public int maxBitrate(HdrEncoding.Family family) {
            return Math.clamp(maxBitrate == null ? 120 : maxBitrate, 1, family.maxMbps());
        }

        public RateControl resolve(HdrEncoding.Family family) {
            Mode active = mode(family);
            int target = bitrate(family);
            return new RateControl(active, quality(family, active), target,
                    active == Mode.VBR ? Math.max(target, maxBitrate(family)) : maxBitrate(family));
        }
    }
}
