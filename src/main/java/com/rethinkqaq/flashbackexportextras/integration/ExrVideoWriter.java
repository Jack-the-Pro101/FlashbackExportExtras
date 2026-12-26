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

import com.moulberry.flashback.exporting.VideoWriter;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.function.Consumer;
import java.util.concurrent.TimeUnit;

/** Converts upstream frames into owned data. Only the render thread touches the coordinator. */
public final class ExrVideoWriter implements VideoWriter {
    private final ExportSession session;
    private final ExportRequest request;
    private final boolean linear;
    private final FrameBufferPool pool;
    private final FrameCoordinator<ExportFrame.Color> frames;
    private final ParallelExrWriter output;
    private final long started = System.nanoTime();
    private final IdentityHashMap<Object, Long> downloads = new IdentityHashMap<>();
    private final HashMap<Long, ExportFrame.Camera> cameras = new HashMap<>();
    private int peak;
    private long backpressureWaitCount;
    private long backpressureWaitNanos;
    private long backpressureWaitMaxNanos;
    private boolean finished, closed;

    /** Every encoding except SDR reads the scene-linear capture instead of Flashback's download. */
    public ExrVideoWriter(ExportSession session, ExrColorEncoding encoding) {
        this(session, encoding, FlashbackExportBridge.waitPump(session));
    }

    ExrVideoWriter(ExportSession session, ExrColorEncoding encoding, Runnable waitPump) {
        this.session = session;
        this.request = session.request;
        this.linear = encoding != ExrColorEncoding.SDR;
        var plan = ExrConcurrencyPolicy.forJob(request, linear);
        pool = new FrameBufferPool(request.width(), request.height(), linear ? 12 : 8, plan.capacity());
        frames = new FrameCoordinator<>(pool.capacity(), ExportFrame.Color::close);
        FlashbackExportExtras.LOGGER.info("EXR {}x{} {} {}: workers={}, limits={}, processors={}, freeBytes={}, "
                        + "capacity={}, frameBudget={}, estimatedWorkerBytes={}, encoderBudget={}",
                request.width(), request.height(), encoding, request.options().compression(),
                plan.workers(), plan.limits(), plan.processors(), plan.freeBytes(), plan.capacity(),
                FrameBufferPool.BUDGET, plan.workerBytes(), plan.encoderBudget());
        if (plan.workerBytes() > plan.encoderBudget() || plan.frameBytes() > FrameBufferPool.BUDGET)
            FlashbackExportExtras.LOGGER.warn("EXR needs more than the default budget for one frame, using one worker");
        output = new ParallelExrWriter(request, encoding, plan, waitPump, session::cancelled);
    }

    public FrameBufferPool pool() { return pool; }
    public boolean finished() { return finished; }
    public long published() { return output.written(); }

    public void beforeCapture(Runnable drainDownloads) {
        output.check();
        drain();
        if (frames.captured() - output.written() < pool.capacity()) return;
        //? if >=26.1 {
        /*if (!linear) {
            // 26.2+ submits the encoder in Flashback's normal frame completion.
            //? if <26.2 {
            org.lwjgl.opengl.GL11.glFlush();
            //?}
            waitForCapacity(drainDownloads, pool.capacity(), TimeUnit.SECONDS.toNanos(120));
            return;
        }
        *///?}
        GpuExportBackendFactory.get().flush();
        drain();
        if (!linear && frames.captured() != frames.submitted()) drainDownloads.run();
        drain();
        if (frames.captured() != frames.submitted())
            throw new IllegalStateException("Incomplete readback at frame " + frames.submitted());
        long start = System.nanoTime();
        try {
            while (frames.captured() - output.written() >= pool.capacity()) output.waitStep(start);
        } finally {
            recordWait(start);
        }
    }

    private void recordWait(long start) {
        long elapsed = System.nanoTime() - start;
        backpressureWaitCount++;
        backpressureWaitNanos += elapsed;
        backpressureWaitMaxNanos = Math.max(backpressureWaitMaxNanos, elapsed);
    }

    //? if >=26.1 {
    /*void waitForCapacity(Runnable pollDownloads, int capacity, long readbackTimeout) {
        long start = System.nanoTime();
        long lastSubmission = frames.submitted();
        long readbackStart = start;
        try {
            while (frames.captured() - output.written() >= capacity) {
                output.check();
                if (frames.submitted() < frames.captured()) {
                    // Flashback polls fenced color callbacks without presenting its drain screen.
                    pollDownloads.run();
                    drain();
                }
                long written = output.written();
                if (frames.captured() - written < capacity) break;
                if (frames.submitted() != lastSubmission || frames.submitted() > written) {
                    lastSubmission = frames.submitted();
                    readbackStart = System.nanoTime();
                }
                if (frames.submitted() == written && System.nanoTime() - readbackStart >= readbackTimeout) {
                    throw new ExportFailedException("GPU readback stalled at frame " + written
                            + ": colorReady=" + frames.ready() + ", depthReady=" + (DepthCaptureState.peek(written) != null)
                            + ", captured=" + frames.captured() + ", submitted=" + frames.submitted() + ", written=" + written);
                }
                output.waitStep(frames.submitted() == written ? readbackStart : start);
            }
            output.check();
        } finally {
            recordWait(start);
        }
    }
    *///?}

    public void capture(long id, DownloadTag target, ExportFrame.Camera camera) {
        frames.capture(id);
        cameras.put(id, camera);
        peak = Math.max(peak, (int)(frames.captured() - output.written()));
        if (!linear) target.flashbackexportextras$onDownload(image -> {
            if (!closed) downloads.put(image, id);
        });
    }

    private long id(Object image, int width, int height) {
        Long id = downloads.remove(image);
        if (id == null || width != request.width() || height != request.height())
            throw new IllegalStateException("Unmatched EXR color download or invalid size");
        return id;
    }

    //? if >=26.1 {
    /*@Override public void encode(com.moulberry.flashback.exporting.ImageFrame image) {
        try (image) {
            if (!linear && !session.cancelled()) {
                long id = id(image, image.width, image.height);
                if (image.format != com.moulberry.flashback.exporting.ImageFrame.Format.RGBA_U8)
                    throw new IllegalArgumentException("Expected RGBA8 color download");
                int[] pixels = new int[image.width * image.height];
                org.lwjgl.system.MemoryUtil.memIntBuffer(image.pixels, pixels.length).get(pixels);
                frames.submit(id, new ExportFrame.Color(pixels, null));
            }
        }
        drain();
    }
    *///?} else {
    @Override public void encode(com.mojang.blaze3d.platform.NativeImage image, java.nio.FloatBuffer audio) {
        try (image) {
            if (!linear && !session.cancelled()) {
                long id = id(image, image.getWidth(), image.getHeight());
                //? if >=1.21.4 {
                /*int[] pixels = image.getPixelsABGR();
                *///?} else {
                int[] pixels = image.getPixelsRGBA();
                //?}
                frames.submit(id, new ExportFrame.Color(pixels, null));
            }
        }
        drain();
    }
    //?}

    private void drain() {
        if (session.cancelled()) return;
        output.check();
        while (frames.submitted() < frames.captured()) {
            long id = frames.submitted();
            if (DepthCaptureState.peek(id) == null) return;
            if (linear) {
                var hdr = SceneLinearHdrCaptureState.poll(id);
                if (hdr == null) return;
                frames.submit(id, new ExportFrame.Color(null, hdr.data));
            }
            if (!frames.ready()) return;
            var depth = DepthCaptureState.poll(id);
            output.submit(new ExportFrame(id, id / request.fps(), request.width(), request.height(),
                    frames.take(), depth, cameras.remove(id), pool));
        }
    }

    @Override
    //? if >=1.21.5 {
    /*public void finish(Consumer<String> status) {
    *///?} else {
    public void finish() {
    //?}
        if (finished || session.cancelled()) return;
        drain();
        output.finish();
        frames.verify(output.written());
        DepthCaptureState.verifyComplete(frames.submitted());
        if (!downloads.isEmpty() || !cameras.isEmpty() || pool.borrowedCount() != 0)
            throw new IllegalStateException("Unmatched EXR data");
        if (linear) SceneLinearHdrCaptureState.verifyComplete(frames.captured(), frames.submitted());
        finished = true;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            output.close();
        } catch (RuntimeException | Error failure) {
            session.failShutdown();
            throw failure;
        } finally {
            frames.discard();
            downloads.clear();
            cameras.clear();
            if (output.failure() != null)
                FlashbackExportExtras.LOGGER.error("EXR worker failure", output.failure());
            double seconds = (System.nanoTime() - started) / 1e9;
            FlashbackExportExtras.LOGGER.info("EXR {} captured={}, submitted={}, encoded={}, published={}, "
                            + "fps={}, avgEncodeMs={}, maxEncodeMs={}, peakQueue={}, peakActive={}, peakFrameBytes={}, "
                            + "backpressureWaits={}, backpressureWaitMs={}, backpressureWaitMaxMs={}, workersStopped={}",
                    finished ? "complete" : session.cancelled() ? "cancelled" : "failed",
                    frames.captured(), frames.submitted(), output.encoded(), output.written(),
                    Math.round(output.written() * 100 / seconds) / 100.0, output.avgMs(), output.maxMs(),
                    output.peak(), output.peakActive(), peak * pool.frameBytes(), backpressureWaitCount,
                    backpressureWaitNanos / 1_000_000, backpressureWaitMaxNanos / 1_000_000, output.terminated());
        }
    }
}
