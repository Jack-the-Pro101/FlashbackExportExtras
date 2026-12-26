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

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** One FFmpeg child fed through standard input. The output thread owns the stream and child lifecycle. */
public final class FfmpegWriter implements FrameWriter<ByteBuffer> {
    private static final int LOG_TAIL = 1500;

    private final Process process;
    private final OutputStream stdin;
    private final byte[] bytes;
    private final long timeoutMillis;
    private final Path log;

    /** @param size bytes per frame, or 0 for a child that reads no input */
    public static FfmpegWriter start(List<String> command, int size, long timeoutMillis, Path log) throws IOException {
        Process process = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(log.toFile()).start();
        return new FfmpegWriter(process, size, timeoutMillis, log);
    }

    FfmpegWriter(Process process, int size, long timeoutMillis, Path log) {
        this.process = process;
        stdin = process.getOutputStream();
        this.bytes = new byte[size];
        this.timeoutMillis = timeoutMillis;
        this.log = log;
    }

    @Override public void write(ByteBuffer frame) throws IOException {
        if (frame.remaining() != bytes.length) throw new IOException("Invalid HDR frame size");
        frame.get(bytes);
        try {
            stdin.write(bytes);
        } catch (IOException broken) {
            // The pipe breaks because FFmpeg stopped. Its own message is the useful one.
            try {
                process.waitFor(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("FFmpeg stopped accepting frames" + logTail(), broken);
        }
    }

    @Override public void finish() throws IOException {
        try {
            stdin.close();
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) throw new IOException("FFmpeg exit timeout");
            if (process.exitValue() != 0)
                throw new IOException("FFmpeg exited with code " + process.exitValue() + logTail());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting for FFmpeg", interrupted);
        } finally {
            close();
        }
    }

    private String logTail() {
        if (log == null) return "";
        try {
            String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).strip();
            return text.isEmpty() ? "" : ":\n" + text.substring(Math.max(0, text.length() - LOG_TAIL));
        } catch (IOException unreadable) {
            return "";
        }
    }

    /** Safe from any thread. */
    @Override public void close() {
        if (process.isAlive()) process.destroyForcibly();
    }

    /** Give a killed child time to release its files, which Windows requires before deleting them. */
    void awaitExit() {
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
