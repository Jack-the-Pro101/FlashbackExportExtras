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
package com.rethinkqaq.flashbackexportextras.integration;

//? if hdr {
import com.moulberry.flashback.exporting.VideoWriter;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;
import org.lwjgl.system.MemoryUtil;
import java.nio.ByteBuffer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

public final class HdrVideoWriter implements VideoWriter {
    private final ExportSession session;
    private final FrameBufferPool budget;
    private final SerialFrameWriter<ByteBuffer> output;
    private final PcmTrack audio;
    private volatile HdrVideoOutput encoder;
    private volatile boolean closed;
    private long captured, submitted;
    private int peak;
    private boolean audioFailed;

    public HdrVideoWriter(ExportSession session, Path path, HdrEncoding encoding) {
        this.session = session;
        var request = session.request;
        budget = new FrameBufferPool(request.width(), request.height(), 8);
        audio = encoding.audioChannels() == 0 ? null
                : new PcmTrack(path.resolveSibling(path.getFileName() + ".pcm"));
        output = new SerialFrameWriter<>("flashbackexportextras-hdr-writer", budget.capacity(), () -> {
            encoder = new HdrVideoOutput(encoding, path, request.width(), request.height(), request.fps(), audio);
            if (closed) encoder.abort();
            return encoder;
        }, MemoryUtil::memFree, FlashbackExportBridge.waitPump(session), session::cancelled);
    }

    public long reserve() {
        output.check();
        drain();
        if (captured - output.written() >= budget.capacity()) {
            GpuExportBackendFactory.get().flush();
            drain();
            HdrVideoCaptureState.verifyComplete(captured, submitted);
            long start = System.nanoTime();
            while (captured - output.written() >= budget.capacity()) output.waitStep(start);
        }
        peak = Math.max(peak, (int)(captured + 1 - output.written()));
        return captured++;
    }

    public void drain() {
        if (session.cancelled()) return;
        HdrVideoCaptureState.Frame frame;
        while ((frame = HdrVideoCaptureState.poll(submitted)) != null) {
            output.submit(frame.data);
            submitted++;
        }
    }

    @Override
    //? if >=26.1 {
    /*public void encode(com.moulberry.flashback.exporting.ImageFrame image) {
    *///?} else {
    public void encode(com.mojang.blaze3d.platform.NativeImage image, java.nio.FloatBuffer samples) {
    //?}
        try (image) {
            //? if >=26.1 {
            /*record(image.audioBuffer);
            *///?} else {
            record(samples);
            //?}
        }
    }

    /** Pixels come from our own capture. Flashback's frame only contributes its sound. */
    private void record(java.nio.FloatBuffer samples) {
        if (audio == null || samples == null || audioFailed || session.cancelled()) return;
        try {
            audio.write(samples);
        } catch (IOException failure) {
            audioFailed = true;
            FlashbackExportExtras.LOGGER.error("Could not store export audio, sound stops early in this video", failure);
        }
    }

    @Override
    //? if >=1.21.5 {
    /*public void finish(Consumer<String> status) {
    *///?} else {
    public void finish() {
    //?}
        if (session.cancelled()) return;
        drain();
        closeAudio();
        output.finish(Long.MAX_VALUE, () -> {
            //? if >=1.21.5 {
            /*status.accept("FFmpeg");
            *///?}
        });
        HdrVideoCaptureState.verifyComplete(captured, output.written());
        FlashbackExportExtras.LOGGER.info("HDR captured={}, submitted={}, written={}, peakQueue={}, peakFrameBytes={}",
                captured, submitted, output.written(), output.peak(), peak * budget.frameBytes());
    }

    @Override public void close() {
        closed = true;
        closeAudio();
        output.close();
        var active = encoder;
        if (active != null) active.abort();
        else if (audio != null) audio.path().toFile().delete();
    }

    private void closeAudio() {
        if (audio == null) return;
        try {
            audio.close();
        } catch (IOException failure) {
            FlashbackExportExtras.LOGGER.error("Could not finish the export audio file", failure);
        }
    }
}
//?}
