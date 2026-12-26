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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.*;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class ExrAdapterTest {
    @TempDir Path dir;

    @Test void exrContainerInitializationPreservesExistingVideoChoice() {
        var config = new com.moulberry.flashback.configuration.FlashbackConfigV1.SubcategoryInternalExport();
        config.container = null;
        FlashbackExportBridge.ensureExrContainer(config);
        assertEquals(com.moulberry.flashback.combo_options.VideoContainer.PNG_SEQUENCE, config.container);
        config.container = com.moulberry.flashback.combo_options.VideoContainer.MP4;
        FlashbackExportBridge.ensureExrContainer(config);
        assertEquals(com.moulberry.flashback.combo_options.VideoContainer.MP4, config.container);
    }

    @Test void exportDialogResolvesInitialDirectoryBeforeOpening() throws Exception {
        Path game = Files.createDirectory(dir.resolve("game"));
        Path home = Files.createDirectory(dir.resolve("home"));
        Path configured = Files.createDirectory(dir.resolve("导出 目录"));
        assertEquals(configured.toString(), FlashbackExportBridge.initialDirectory(
                configured.toString(), game, home.toString()));
        Files.delete(configured);
        Path file = Files.createFile(dir.resolve("file"));
        for (String invalid : new String[]{null, "", "  ", "bad\0path", configured.toString(), file.toString()}) {
            assertEquals(game.toString(), FlashbackExportBridge.initialDirectory(invalid, game, home.toString()));
        }
        assertEquals(home.toString(), FlashbackExportBridge.initialDirectory(null, configured, home.toString()));
        assertThrows(IllegalStateException.class, () -> FlashbackExportBridge.initialDirectory(null, configured, null));
    }

    @Test void exportDialogCanReopenAfterCancellation() {
        var pending = new CompletableFuture<String>();
        var first = FlashbackExportBridge.selectOnce(() -> pending);
        assertNull(FlashbackExportBridge.selectOnce(() -> fail("Duplicate dialog")).join());
        pending.complete(null);
        assertNull(first.join());
        assertEquals("ok", FlashbackExportBridge.selectOnce(() -> CompletableFuture.completedFuture("ok")).join());
    }

    //? if sdl {
    /*@Test void dialogFailuresDoNotEscapeTheRenderThreadOrBlockRetry() {
        assertNull(FlashbackExportBridge.selectOnce(() -> { throw new IllegalStateException("open"); }).join());
        assertNull(FlashbackExportBridge.selectOnce(() ->
                CompletableFuture.failedFuture(new IllegalStateException("callback"))).join());
        assertEquals("ok", FlashbackExportBridge.selectOnce(() -> CompletableFuture.completedFuture("ok")).join());
    }
    *///?}

    @Test void delayedColorReadbacksKeepTheirCapturedId() throws Exception {
        var options = new ExportRequest.Options(ExportMode.EXR, "shot", ExrCompression.NONE,
                true, ExrColorEncoding.SDR, true, 1000, 203, 10, java.util.Map.of(), "medium", false, CameraPathExporter.Format.GLB, false);
        var session = new ExportSession(new ExportRequest(dir, 3, 2, 24, 0, 2, options));
        try (var writer = new ExrVideoWriter(session, ExrColorEncoding.SDR, () -> {})) {
            DepthCaptureState.begin(writer.pool());
            var first = new AtomicReference<Consumer<Object>>();
            var second = new AtomicReference<Consumer<Object>>();
            for (int i = 0; i < 2; i++) {
                long id = DepthCaptureState.reserveExportFrameId();
                DepthCaptureState.markCaptureSubmitted(id);
                writer.capture(id, (i == 0 ? first : second)::set, new ExportFrame.Camera(i,0,0,0,0,70));
                DepthCaptureState.submit(new DepthCaptureState.DepthFrame(id, writer.pool().acquire(),
                        new ProjectionData(-1,0,0,1,true), DepthCaptureState.Encoding.STANDARD_NDC, "test"));
            }
            for (var callback : java.util.List.of(second, first)) {
                //? if >=26.1 {
                /*var image = new com.moulberry.flashback.exporting.ImageFrame(3, 2,
                        com.moulberry.flashback.exporting.ImageFrame.Format.RGBA_U8, true);
                callback.get().accept(image);
                writer.encode(image);
                *///?} else {
                var image = new com.mojang.blaze3d.platform.NativeImage(3, 2, true);
                callback.get().accept(image);
                writer.encode(image, null);
                //?}
                if (callback == second) assertFalse(Files.exists(dir.resolve("0000.exr")));
            }
            //? if >=1.21.5 {
            /*writer.finish(ignored -> {});
            *///?} else {
            writer.finish();
            //?}
            assertTrue(Files.size(dir.resolve("0000.exr")) > 0);
            assertTrue(Files.size(dir.resolve("0001.exr")) > 0);
        } finally {
            DepthCaptureState.reset();
        }
    }

    //? if >=26.1 {
    /*@Test void backpressurePollsColorReadbacksWithoutFinalDrain() throws Exception {
        var options = new ExportRequest.Options(ExportMode.EXR, "shot", ExrCompression.NONE,
                true, ExrColorEncoding.SDR, true, 1000, 203, 10, java.util.Map.of(), "medium", false, CameraPathExporter.Format.GLB, false);
        var session = new ExportSession(new ExportRequest(dir, 3, 2, 24, 0, 4, options));
        var callbacks = new ArrayList<Consumer<Object>>();
        try (var writer = new ExrVideoWriter(session, ExrColorEncoding.SDR, () -> {})) {
            DepthCaptureState.begin(writer.pool());
            int capacity = writer.pool().capacity();
            for (int i = 0; i < capacity; i++) {
                long id = DepthCaptureState.reserveExportFrameId();
                DepthCaptureState.markCaptureSubmitted(id);
                writer.capture(id, callbacks::add, new ExportFrame.Camera(i, 0, 0, 0, 0, 70));
                DepthCaptureState.submit(new DepthCaptureState.DepthFrame(id, writer.pool().acquire(),
                        new ProjectionData(-1, 0, 0, 1, true), DepthCaptureState.Encoding.STANDARD_NDC, "test"));
            }

            var polls = new java.util.concurrent.atomic.AtomicInteger();
            writer.waitForCapacity(() -> {
                if (polls.getAndIncrement() != 2) return;
                int index = 0;
                var image = new com.moulberry.flashback.exporting.ImageFrame(3, 2,
                        com.moulberry.flashback.exporting.ImageFrame.Format.RGBA_U8, true);
                callbacks.get(index).accept(image);
                writer.encode(image);
            }, capacity, 5_000_000_000L);

            assertTrue(polls.get() >= 3, "backpressure should poll completed colors");

            for (int index = 1; index < capacity; index++) {
                var image = new com.moulberry.flashback.exporting.ImageFrame(3, 2,
                        com.moulberry.flashback.exporting.ImageFrame.Format.RGBA_U8, true);
                callbacks.get(index).accept(image);
                writer.encode(image);
            }
            writer.finish(ignored -> {});
            assertEquals(capacity, writerOutputCount(dir));
        } finally {
            DepthCaptureState.reset();
        }
    }

    @Test @org.junit.jupiter.api.Timeout(10)
    void oneSlotWaitsForDelayedDepthAndReleasesEachFrame() throws Exception {
        var session = newSession();
        var pending = new AtomicReference<DepthCaptureState.DepthFrame>();
        try (var writer = new ExrVideoWriter(session, ExrColorEncoding.SDR, () -> {
            var depth = pending.getAndSet(null);
            if (depth != null) DepthCaptureState.submit(depth);
        })) {
            DepthCaptureState.begin(writer.pool());
            for (int i = 0; i < 5; i++) {
                var callback = new AtomicReference<Consumer<Object>>();
                long id = DepthCaptureState.reserveExportFrameId();
                DepthCaptureState.markCaptureSubmitted(id);
                writer.capture(id, callback::set, new ExportFrame.Camera(i,0,0,0,0,70));
                var image = new com.moulberry.flashback.exporting.ImageFrame(3, 2,
                        com.moulberry.flashback.exporting.ImageFrame.Format.RGBA_U8, true);
                callback.get().accept(image);
                writer.encode(image);
                pending.set(new DepthCaptureState.DepthFrame(id, writer.pool().acquire(),
                        new ProjectionData(-1,0,0,1,true), DepthCaptureState.Encoding.STANDARD_NDC, "test"));
                writer.waitForCapacity(() -> {}, 1, 5_000_000_000L);
                assertTrue(Files.exists(dir.resolve("%04d.exr".formatted(i))));
            }
            writer.finish(ignored -> {});
            assertEquals(5, writerOutputCount(dir));
        } finally {
            DepthCaptureState.reset();
        }
    }

    @Test @org.junit.jupiter.api.Timeout(5)
    void stalledReadbackReportsMissingFrameAndAllowsCancellation() {
        var session = newSession();
        try (var writer = new ExrVideoWriter(session, ExrColorEncoding.SDR, session::cancel)) {
            DepthCaptureState.begin(writer.pool());
            writer.capture(0, ignored -> {}, new ExportFrame.Camera(0,0,0,0,0,70));
            var error = assertThrows(IllegalStateException.class, () -> writer.waitForCapacity(() -> {}, 1, 0));
            assertTrue(error.getMessage().contains("GPU readback stalled at frame 0"));
            assertThrows(java.util.concurrent.CancellationException.class,
                    () -> writer.waitForCapacity(() -> {}, 1, 5_000_000_000L));
            assertTrue(session.cancelled());
        } finally {
            DepthCaptureState.reset();
        }
    }

    private ExportSession newSession() {
        var options = new ExportRequest.Options(ExportMode.EXR, "shot", ExrCompression.NONE,
                true, ExrColorEncoding.SDR, true, 1000, 203, 10, java.util.Map.of(), "medium", false, CameraPathExporter.Format.GLB, false);
        var session = new ExportSession(new ExportRequest(dir, 3, 2, 24, 0, 4, options));
        session.start();
        return session;
    }
    *///?}

    private static long writerOutputCount(Path directory) throws java.io.IOException {
        try (var files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".exr")).count();
        }
    }
}
