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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;
import static com.rethinkqaq.flashbackexportextras.exporting.DepthCaptureState.Encoding.*;

class ExportPipelineTest {
    @TempDir Path dir;

    @Test void exrJobsAtomicallyReserveDistinctSequenceDirectories() throws Exception {
        var options = new ExportRequest.Options(ExportMode.EXR, "home", ExrCompression.ZIP,
                true, ExrColorEncoding.SDR, false, 1000, 203, 10, java.util.Map.of(), "medium", false, CameraPathExporter.Format.GLB, false);
        var request = new ExportRequest(dir.resolve("home"), 1, 1, 24, 0, 1, options);
        var first = request.reserveExrDirectory();
        Files.writeString(first.output().resolve("0000.exr"), "first");
        Files.writeString(first.output().resolve("0001.exr"), "tail");
        var second = request.reserveExrDirectory();
        Files.writeString(second.output().resolve("0000.exr"), "second");
        assertEquals("home_2", second.output().getFileName().toString());
        assertEquals("first", Files.readString(first.output().resolve("0000.exr")));
        assertEquals("tail", Files.readString(first.output().resolve("0001.exr")));
        assertFalse(Files.exists(second.output().resolve("0001.exr")));
        Files.createFile(dir.resolve("home_3"));
        // The chosen folder can disappear while the job waits. The job wraps this in an ExportFailedException.
        var gone = new ExportRequest(dir.resolve("gone").resolve("home"), 1, 1, 24, 0, 1, options);
        assertThrows(IOException.class, gone::reserveExrDirectory);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Future<ExportRequest>>();
            for (int i = 0; i < 4; i++) jobs.add(executor.submit(request::reserveExrDirectory));
            var unique = new HashSet<Path>();
            for (var job : jobs) assertTrue(unique.add(job.get().output()));
            assertEquals(4, unique.size());
        }
        assertEquals("home_2.glb", CameraPathExporter.sibling(second.output(), true,
                CameraPathExporter.Format.GLB).getFileName().toString());
    }

    @Test void unavailableHdrFallsBackPerJobWithoutLosingPreferences() {
        for (var mode : List.of(ExportMode.EXR, ExportMode.HDR10, ExportMode.S_LOG3)) {
            var saved = new ExportRequest.Options(mode, "shot", ExrCompression.ZIP, true, ExrColorEncoding.ACES_CCT,
                    true, 1000, 203, 10, java.util.Map.of(), "medium", true, CameraPathExporter.Format.GLB, true, 3, 75);
            var request = saved.forRuntime(false);
            assertEquals(3, request.exrMaxThreads());
            assertEquals(75, request.exrMemoryPercent());
            assertEquals(mode == ExportMode.EXR ? ExportMode.EXR : ExportMode.VIDEO, request.mode());
            assertFalse(request.sceneLinear());
            assertTrue(request.transparent());
            assertTrue(request.camera());
            assertSame(saved, saved.forRuntime(true));
            assertEquals(mode, saved.mode());
            assertTrue(saved.sceneLinear());
            assertEquals(ExrColorEncoding.ACES_CCT, saved.color());
        }
    }

    @Test void frameWindowRejectsDuplicatesMissingAndStaleData() {
        List<Integer> freed = new ArrayList<>();
        var frames = new FrameCoordinator<Integer>(2, freed::add);
        frames.capture(0);
        frames.capture(1);
        assertThrows(IllegalStateException.class, () -> frames.capture(2));
        frames.submit(1, 11);
        assertFalse(frames.ready());
        assertThrows(IllegalStateException.class, () -> frames.submit(1, 21));
        assertThrows(IllegalStateException.class, () -> frames.verify(2));
        frames.submit(0, 10);
        assertEquals(10, frames.take());
        assertEquals(11, frames.take());
        assertThrows(IllegalStateException.class, () -> frames.submit(0, 12));
        assertThrows(IllegalStateException.class, () -> frames.verify(1));
        frames.verify(2);
        assertEquals(List.of(21,12), freed);
    }

    @Test void depthReordersAndReleasesOnce() {
        List<Long> freed = new ArrayList<>();
        var queue = new FrameIndexedQueue<Long>("test depth", Long::longValue, freed::add);
        queue.submit(1L);
        assertNull(queue.poll(0));
        queue.submit(0L);
        assertEquals(0, queue.poll(0));
        queue.submit(1L);
        assertThrows(IllegalStateException.class, () -> queue.poll(1));
        queue.reset();
        queue.reset();
        assertEquals(List.of(1L, 1L), freed);
    }

    @Test void budgetIncludesDepthAndHdr() {
        var hd = new FrameBufferPool(1920,1080,8);
        assertEquals(4, hd.capacity());
        assertEquals(4, new FrameBufferPool(3840,2160,8).capacity());
        assertEquals(2, new FrameBufferPool(3840,2160,12).capacity());
        assertEquals(1, new FrameBufferPool(7680,4320,12).capacity());
        var buf = hd.acquire();
        var other = new FrameBufferPool(1920,1080,8);
        other.release(buf);
        assertNotSame(buf, other.acquire());
        assertEquals(1, hd.borrowedCount());
        hd.release(buf);
        hd.release(buf);
        assertSame(buf, hd.acquire());
        assertNotSame(buf, hd.acquire());
    }

    @Test void projectionInversion() {
        for (boolean zero : new boolean[]{true, false}) {
            for (boolean reverse : new boolean[]{true, false}) {
                float near = reverse ? 400 : 0.1f, far = reverse ? 0.1f : 400;
                for (var matrix : List.of(new org.joml.Matrix4f().setPerspective(1f, 1f, near, far, zero),
                        new org.joml.Matrix4f().setOrtho(-1, 1, -1, 1, near, far, zero))) {
                    var projection = new ProjectionData(matrix.m22(), matrix.m23(), matrix.m32(), matrix.m33(), zero);
                    assertEquals(reverse, projection.reversed());
                    for (float z : new float[]{0.1f, 2f, 50f, 399f}) {
                        float ndc = matrix.transformProject(new org.joml.Vector3f(0,0,-z)).z;
                        float sample = zero ? ndc : 0.5f * (ndc + 1);
                        var encoding = reverse ? REVERSED_NDC : STANDARD_NDC;
                        assertEquals(z, projection.convert(sample, encoding, true), Math.max(.0001f, z * .001f));
                        assertEquals(reverse ? 1 - sample : sample, projection.convert(sample, encoding, false));
                        assertEquals(z, projection.convert(z, LINEAR_WORLD_METERS, true));
                    }
                }
            }
        }
    }

    @Test void singleWriterOwnsAndClosesEveryPacket() {
        List<Integer> writes = new ArrayList<>(), released = new ArrayList<>();
        Set<Thread> threads = new HashSet<>();
        try (var serial = new SerialFrameWriter<Integer>("test", 2, () -> new FrameWriter<Integer>() {
            public void write(Integer frame) { writes.add(frame); threads.add(Thread.currentThread()); }
            public void close() { threads.add(Thread.currentThread()); }
        }, released::add, () -> {}, () -> false)) {
            for (int i = 0; i < 20; i++) serial.submit(i);
            serial.finish();
            serial.finish();
            assertEquals(20, serial.written());
            assertEquals(1, threads.size());
            assertFalse(threads.contains(Thread.currentThread()));
            assertEquals(java.util.stream.IntStream.range(0,20).boxed().toList(), writes);
            assertEquals(writes, released);
        }
    }

    @Test void cancellationDoesNotFreeInUseBuffers() throws Exception {
        CountDownLatch writing = new CountDownLatch(1), unblock = new CountDownLatch(1), closed = new CountDownLatch(1);
        var released = new CopyOnWriteArrayList<Integer>();
        try (var serial = new SerialFrameWriter<Integer>("test", 1, () -> new FrameWriter<Integer>() {
            public void write(Integer frame) {
                writing.countDown();
                try { unblock.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new AssertionError(e); }
            }
            public void close() { closed.countDown(); }
        }, released::add, () -> {}, () -> false)) {
            serial.submit(0);
            assertTrue(writing.await(5, TimeUnit.SECONDS));
            serial.submit(1);
            serial.close();
            assertEquals(List.of(1), released);
            unblock.countDown();
            assertTrue(closed.await(5, TimeUnit.SECONDS));
            assertEquals(List.of(1,0), released);
        } finally { unblock.countDown(); }
    }

    @Test void outputFailureReachesProducer() {
        AtomicInteger releases = new AtomicInteger();
        try (var writer = new SerialFrameWriter<Integer>("test", 1, () -> new FrameWriter<Integer>() {
            public void write(Integer frame) throws IOException { throw new IOException("full"); }
            public void close() {}
        }, frame -> releases.incrementAndGet(), () -> {}, () -> false)) {
            writer.submit(0);
            assertInstanceOf(IOException.class, assertThrows(IllegalStateException.class, writer::finish).getCause());
            assertEquals(1, releases.get());
        }
    }

    @Test void sessionSnapshotsRemainIndependent() {
        List<ExportSession> jobs = new ArrayList<>();
        for (var mode : ExportMode.values()) {
            var options = new ExportRequest.Options(mode, "shot", ExrCompression.ZIP, true, ExrColorEncoding.SDR,
                    false, 1000, 203, 10, java.util.Map.of(), "medium", true, CameraPathExporter.Format.GLB, true);
            jobs.add(new ExportSession(new ExportRequest(dir, 10, 20, 23.976, 1, 2, options)));
        }
        assertEquals(ExportMode.values().length, jobs.stream().map(job -> job.request.options().mode()).distinct().count());
        jobs.forEach(ExportSession::start);
        jobs.get(0).cancel();
        jobs.get(1).fail();
        jobs.get(2).drain();
        jobs.get(2).complete();
        assertTrue(jobs.get(0).cancelled());
        jobs.get(0).failShutdown();
        assertEquals(ExportSession.State.FAILED, jobs.get(0).state());
        assertEquals(ExportSession.State.FAILED, jobs.get(1).state());
        assertEquals(ExportSession.State.COMPLETED, jobs.get(2).state());
    }
}
