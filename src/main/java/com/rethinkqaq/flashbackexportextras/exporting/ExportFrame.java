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

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public record ExportFrame(long id, double timestamp, int width, int height, Color color,
                          DepthCaptureState.DepthFrame depth, Camera camera, FrameBufferPool pool)
        implements AutoCloseable {
    public record Camera(double x, double y, double z, float yaw, float pitch, float fov) {}
    public enum Encoding { SDR_ABGR8, LINEAR_RGBA16F }

    public static final class Color implements AutoCloseable {
        public final int[] pixels;
        public final ByteBuffer linear;
        public final Encoding encoding;
        private final AtomicBoolean released = new AtomicBoolean();

        public Color(int[] pixels, ByteBuffer linear) {
            if ((pixels == null) == (linear == null)) throw new IllegalArgumentException("Expected one color source");
            this.pixels = pixels;
            this.linear = linear;
            encoding = linear == null ? Encoding.SDR_ABGR8 : Encoding.LINEAR_RGBA16F;
        }

        private boolean release() {
            if (!released.compareAndSet(false, true)) return false;
            SceneLinearHdrCaptureState.release(linear);
            return true;
        }

        @Override public void close() { release(); }
    }

    @Override public void close() {
        if (color.release()) pool.release(depth.data);
    }
}
