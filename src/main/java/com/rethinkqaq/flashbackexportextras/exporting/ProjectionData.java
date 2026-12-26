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

/** Immutable Z/W rows for a right-handed perspective or orthographic projection.
 * Framebuffer Z always arrives in [0,1], independently of the device clip range.
 */
public record ProjectionData(float zz, float zw, float wz, float ww, boolean zeroToOne) {
    public ProjectionData {
        if (!Float.isFinite(zz + zw + wz + ww) || zz * ww == zw * wz)
            throw new IllegalArgumentException("Degenerate depth projection");
    }

    public boolean reversed() { return zz * ww - zw * wz > 0; }

    public float convert(float sample, DepthCaptureState.Encoding source, boolean linear) {
        if (source == DepthCaptureState.Encoding.LINEAR_WORLD_METERS) return sample;
        boolean reverse = source == DepthCaptureState.Encoding.REVERSED_NDC;
        if (!linear) return reverse ? 1f - sample : sample;
        // Invert clipZ/clipW directly. Avoid cancelling tiny reversed-Z samples.
        double projected = reverse == reversed() ? sample : 1.0 - sample;
        double ndc = zeroToOne ? projected : 2 * projected - 1;
        double divisor = zz - ndc * zw;
        return divisor == 0 ? Float.POSITIVE_INFINITY : (float)((wz - ndc * ww) / divisor);
    }
}
