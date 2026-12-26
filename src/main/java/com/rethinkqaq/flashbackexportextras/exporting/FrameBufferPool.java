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
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;

/** JVM-owned direct storage. A session never admits more than capacity() frames. */
public final class FrameBufferPool {
    public static final long BUDGET = 256L << 20;
    private final ArrayDeque<FloatBuffer> free = new ArrayDeque<>();
    private final IdentityHashMap<FloatBuffer, Boolean> borrowed = new IdentityHashMap<>();
    private final int pixels, capacity;
    private final long frameBytes;

    public FrameBufferPool(int width, int height, int bytesPerPixel) {
        this(width, height, bytesPerPixel, 4);
    }

    public FrameBufferPool(int width, int height, int bytesPerPixel, int limit) {
        pixels = Math.multiplyExact(width, height);
        if (width <= 0 || height <= 0 || bytesPerPixel <= 0 || limit < 1) throw new IllegalArgumentException();
        frameBytes = (long) pixels * bytesPerPixel;
        capacity = Math.clamp(BUDGET / frameBytes, 1, limit);
    }

    public int capacity() { return capacity; }
    public long frameBytes() { return frameBytes; }

    public synchronized FloatBuffer acquire() {
        if (borrowed.size() >= capacity) throw new IllegalStateException("Depth frame budget exhausted");
        var buffer = free.pollFirst();
        if (buffer == null) buffer = ByteBuffer.allocateDirect(Math.multiplyExact(pixels, 4))
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        borrowed.put(buffer, Boolean.TRUE);
        return buffer.clear();
    }

    public synchronized void release(FloatBuffer buffer) {
        if (borrowed.remove(buffer) != null) free.addLast(buffer);
    }

    public synchronized int borrowedCount() { return borrowed.size(); }
}
