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

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Interleaved float PCM on disk. Written by the render thread, read only after {@link #close()}. */
public final class PcmTrack implements AutoCloseable {
    private final Path path;
    private OutputStream output;
    private byte[] bytes = new byte[0];
    private volatile long samples;

    public PcmTrack(Path path) { this.path = path; }

    public void write(FloatBuffer audio) throws IOException {
        int count = audio.remaining();
        if (count == 0) return;
        if (output == null) output = new BufferedOutputStream(Files.newOutputStream(path));
        if (bytes.length < count * Float.BYTES) bytes = new byte[count * Float.BYTES];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(audio.duplicate());
        output.write(bytes, 0, count * Float.BYTES);
        samples += count;
    }

    public Path path() { return path; }
    public boolean isEmpty() { return samples == 0; }

    @Override public void close() throws IOException {
        OutputStream closing = output;
        output = null;
        if (closing != null) closing.close();
    }
}
