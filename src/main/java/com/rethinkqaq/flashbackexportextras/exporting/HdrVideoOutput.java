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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

/**
 * Encodes RGBA64 frames, then adds the recorded audio in a stream-copy pass.
 * Java cannot hand a child extra pipes, so audio waits on disk until the video is done.
 * Everything except {@link #abort()} runs on the output worker.
 */
public final class HdrVideoOutput implements FrameWriter<ByteBuffer> {
    // Slow presets keep encoding long after the last frame. Cancelling the export kills the child.
    private static final long TIMEOUT = TimeUnit.DAYS.toMillis(1);

    private final HdrEncoding encoding;
    private final Path output, video, log;
    private final PcmTrack audio;
    private volatile FfmpegWriter active;
    private volatile boolean aborted;
    private boolean finished;

    /** @param audio null when the export has no audio. The caller closes it before finishing. */
    public HdrVideoOutput(HdrEncoding encoding, Path output, int width, int height, double fps,
                          PcmTrack audio) throws IOException {
        this.encoding = encoding;
        this.output = output.toAbsolutePath();
        this.audio = audio;
        video = audio == null ? this.output : sibling(this.output, ".video");
        log = this.output.resolveSibling(this.output.getFileName() + ".log");
        Files.createDirectories(this.output.getParent());
        try {
            launch(encoding.videoCommand(video, width, height, fps),
                    Math.multiplyExact(Math.multiplyExact(width, height), 8));
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /** Keep the extension last, FFmpeg picks the container from it. */
    static Path sibling(Path output, String suffix) {
        String name = output.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return output.resolveSibling(dot <= 0 ? name + suffix : name.substring(0, dot) + suffix + name.substring(dot));
    }

    private void launch(java.util.List<String> command, int frameBytes) throws IOException {
        FlashbackExportExtras.LOGGER.info("Starting FFmpeg: {}", String.join(" ", command));
        try {
            active = FfmpegWriter.start(command, frameBytes, TIMEOUT, log);
        } catch (IOException failure) {
            throw new IOException("Could not start FFmpeg. Install it and make sure it is on the PATH", failure);
        }
        if (aborted) active.close();
    }

    @Override public void write(ByteBuffer frame) throws IOException { active.write(frame); }

    @Override public void finish() throws IOException {
        active.finish();
        if (audio != null) {
            if (audio.isEmpty() || !addAudio()) Files.move(video, output, StandardCopyOption.REPLACE_EXISTING);
        }
        finished = !aborted;
    }

    /** A finished video is worth keeping even if its audio track cannot be added. */
    private boolean addAudio() throws IOException {
        String preferred = encoding.audioEncoder();
        // MP4 and MOV reject some codecs that Flashback offers for them.
        return mux(preferred) || (!preferred.equals("aac") && mux("aac"));
    }

    private boolean mux(String audioEncoder) throws IOException {
        try {
            launch(encoding.muxCommand(video, audio.path(), output, audioEncoder), 0);
            active.finish();
            return true;
        } catch (IOException failure) {
            if (aborted) throw failure;
            FlashbackExportExtras.LOGGER.error("Could not add {} audio to the HDR export", audioEncoder, failure);
            return false;
        }
    }

    /** Stop the child from another thread. The worker still owns cleanup. */
    public void abort() {
        aborted = true;
        FfmpegWriter child = active;
        if (child != null) child.close();
    }

    @Override public void close() {
        if (active != null) {
            active.close();
            active.awaitExit();
        }
        delete(log);
        if (audio != null) {
            delete(video);
            delete(audio.path());
        }
        if (!finished) delete(output);
    }

    private static void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            FlashbackExportExtras.LOGGER.warn("Could not delete temporary export file {}", path, failure);
        }
    }
}
