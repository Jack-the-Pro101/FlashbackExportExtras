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

/** The transparent render target is composited over black, so RGB is already
 * associated. Decode straight sRGB and associate once in the EXR linear domain.
 * Preserve additive RGB at zero coverage. Linear HDR bypasses this table. */
final class ExrColor {
    private static final float[] TABLE = new float[256 * 256];
    static {
        for (int a = 0; a < 256; a++) {
            double coverage = a == 0 ? 1 : a / 255.0;
            for (int c = 0; c < 256; c++) {
                double value = c / (255 * coverage);
                double linear = value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
                TABLE[a * 256 + c] = (float) (linear * coverage);
            }
        }
    }

    static float linear(int component, int alpha) {
        return TABLE[alpha * 256 + component];
    }
}
