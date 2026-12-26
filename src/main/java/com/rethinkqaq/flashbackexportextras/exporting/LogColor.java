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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;

/**
 * Converts linear Rec.709 light (1.0 = SDR white) to a log grading encoding.
 * Curves are tabulated for every 16-bit float. EXR colour is stored at that precision anyway.
 */
public final class LogColor {
    /** The 16-bit PQ (ST 2084) code of a brightness in nits. */
    public static int pq16(double nits) {
        double power = Math.pow(Math.clamp(nits / 10000.0, 0.0, 1.0), 2610.0 / 16384);
        double code = Math.pow((3424.0 / 4096 + 2413.0 / 128 * power) / (1 + 2392.0 / 128 * power), 2523.0 / 32);
        return (int) Math.round(Math.min(code, 1.0) * 65535);
    }

    /** Linear BT.709 to BT.2020, both D65. */
    private static final float[] TO_BT2020 = {
            0.6274039149f, 0.3292830288f, 0.0433130674f,
            0.0690972880f, 0.9195404053f, 0.0113623152f,
            0.0163914394f, 0.0880133063f, 0.8955952525f};
    /** Linear BT.709 to ACES AP1, Bradford-adapted from D65 to the ACES white. */
    private static final float[] TO_AP1 = {
            0.6130974024f, 0.3395231462f, 0.0473794514f,
            0.0701937225f, 0.9163538791f, 0.0134523985f,
            0.0206155929f, 0.1095697729f, 0.8698146342f};
    /** SDR white sits at 90% scene reflectance, as in the S-Log3 video shader. */
    private static final double SLOG3_WHITE = 0.9;

    private static final class SLog3 { static final LogColor INSTANCE = new LogColor(TO_BT2020, true); }
    private static final class AcesCct { static final LogColor INSTANCE = new LogColor(TO_AP1, false); }

    final float[] matrix;
    private final float[] table = new float[1 << 16];

    private LogColor(float[] matrix, boolean slog3) {
        this.matrix = matrix;
        for (int half = 0; half < table.length; half++) {
            float linear = Float.float16ToFloat((short) half);
            if (Float.isNaN(linear)) linear = 0;
            linear = Math.clamp(linear, -65504f, 65504f);
            table[half] = (float) (slog3 ? sLog3(linear * SLOG3_WHITE) : acesCct(linear));
        }
    }

    static LogColor of(ExrColorEncoding encoding) {
        return switch (encoding) {
            case S_LOG3 -> SLog3.INSTANCE;
            case ACES_CCT -> AcesCct.INSTANCE;
            default -> throw new IllegalArgumentException("Not a log encoding: " + encoding);
        };
    }

    float encode(int row, float r, float g, float b) {
        float linear = matrix[row * 3] * r + matrix[row * 3 + 1] * g + matrix[row * 3 + 2] * b;
        return table[Float.floatToFloat16(linear) & 0xffff];
    }

    /** Sony "Technical Summary for S-Gamut3.Cine/S-Log3 and S-Gamut3/S-Log3", as a 0-1 code value. */
    static double sLog3(double reflection) {
        return reflection >= 0.01125
                ? (420 + Math.log10((reflection + 0.01) / 0.19) * 261.5) / 1023
                : (reflection * (171.2102946929 - 95) / 0.01125 + 95) / 1023;
    }

    /** AMPAS S-2016-001. */
    static double acesCct(double linear) {
        return linear > 0.0078125
                ? (Math.log(linear) / Math.log(2) + 9.72) / 17.52
                : linear * 10.5402377416545 + 0.0729055341958355;
    }
}
