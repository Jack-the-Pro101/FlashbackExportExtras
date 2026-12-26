package com.rethinkqaq.flashbackexportextras.exporting;

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrCompression;
import com.rethinkqaq.flashbackexportextras.exporting.MultiLayerExrWriter.Pending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class ParallelExrWriterTest {
    @TempDir Path dir;
    private final FrameBufferPool pool = new FrameBufferPool(1, 1, 8, 10);
    private final AtomicInteger closed = new AtomicInteger();
    private final AtomicBoolean cancelled = new AtomicBoolean();

    private class TestEncoder implements ParallelExrWriter.Encoder {
        final Thread owner = Thread.currentThread();

        @Override public Pending encode(ExportFrame frame) throws IOException {
            assertSame(owner, Thread.currentThread());
            var file = Files.createTempFile(dir, "test", ".tmp");
            Files.writeString(file, Long.toString(frame.id()));
            return new Pending(frame.id(), file);
        }

        @Override public void close() {
            assertSame(owner, Thread.currentThread());
            closed.incrementAndGet();
        }
    }

    private ParallelExrWriter writer(int n, ParallelExrWriter.Factory factory) {
        return new ParallelExrWriter(n, n + 2, factory, () -> {}, cancelled::get, TimeUnit.SECONDS.toNanos(5));
    }

    private ExportFrame frame(long id) {
        var depth = new DepthCaptureState.DepthFrame(id, pool.acquire(), new ProjectionData(-1,0,0,1,true),
                DepthCaptureState.Encoding.STANDARD_NDC, "test");
        return new ExportFrame(id, 0, 1, 1, new ExportFrame.Color(new int[1], null), depth, null, pool);
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5, TimeUnit.SECONDS)); }
        catch (InterruptedException e) { throw new AssertionError(e); }
    }

    private static void until(BooleanSupplier condition) {
        long start = System.nanoTime();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(5)) fail("Timed out");
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
    }

    private void checkClean(int expected) throws IOException {
        assertEquals(expected, closed.get());
        assertEquals(0, pool.borrowedCount());
        try (var files = Files.list(dir)) {
            assertFalse(files.anyMatch(p -> p.toString().endsWith(".tmp")));
        }
    }

    @Test void budgetsRespectAllLimits() {
        int[][] cases = {{1920,1080,8,10},{1440,2560,6,8},{3840,2160,4,4},{7680,4320,1,1}};
        long free = 8L << 30;
        for (int[] c : cases) {
            var plan = ExrConcurrencyPolicy.calculate(c[0], c[1], false, ExrCompression.ZIPS, 0, 50, 32, free);
            assertEquals(c[2], plan.workers());
            assertEquals(c[3], plan.capacity());
        }
        assertEquals(1, plan(1, 0, free).workers());
        assertEquals(3, plan(5, -1, free).workers());
        assertEquals(1, plan(32, 1, free).workers());
        assertEquals(8, plan(32, 99, free).workers());
        assertEquals(4, plan(32, 0, -1).workers());
        assertEquals(1, plan(32, 0, 200L << 20).workers());
        assertEquals(2, ExrConcurrencyPolicy.calculate(1920,1080,true,ExrCompression.NONE,0,50,32,free).workers());
        assertEquals(2, ExrConcurrencyPolicy.calculate(3840,2160,true,ExrCompression.ZIP,0,50,32,free).capacity());
        assertThrows(ExportFailedException.class, () -> plan(32,0, 64L << 20));
        assertThrows(ArithmeticException.class, () -> ExrConcurrencyPolicy.calculate(
                Integer.MAX_VALUE, Integer.MAX_VALUE, true, ExrCompression.NONE, 0, 50, 32, free));
    }

    @Test void memoryShareSetsTheWorkerCount() {
        // 1440p with 1513 MiB available: one worker with the original mod's fixed 25%.
        assertEquals(1, share(25, 1513).workers());
        assertEquals(2, share(50, 1513).workers());
        assertEquals(5, share(90, 1513).workers());
        assertEquals(6, share(50, 1513).workersWithoutMemoryLimit());
        assertEquals(6, share(90, 64 << 10).workers());
        // The writer needs room for one frame per worker, whatever the share.
        for (int[] size : new int[][]{{1280,720},{1920,1080},{2560,1440},{3840,2160},{7680,4320}})
            for (int percent = 10; percent <= 90; percent += 10)
                for (long mib = 5 << 10; mib < 20 << 10; mib += 97) {
                    var plan = ExrConcurrencyPolicy.calculate(size[0], size[1], true, ExrCompression.ZIP, 0, percent, 32, mib << 20);
                    assertTrue(plan.workers() <= plan.capacity(), plan::toString);
                }
    }

    private static ExrConcurrencyPolicy share(int percent, long mib) {
        return ExrConcurrencyPolicy.calculate(2560, 1440, true, ExrCompression.ZIP, 0, percent, 12, mib << 20);
    }

    @Test void linuxCountsReclaimableMemory() {
        var meminfo = List.of("MemTotal:       16196052 kB", "MemFree:          803040 kB", "MemAvailable:    4869852 kB");
        long total = 16196052L << 10, free = 803040L << 10;
        assertEquals(4869852L << 10, ExrConcurrencyPolicy.availableMemory(meminfo, free, total));
        // A container's own limit wins over the host's figure.
        assertEquals(free, ExrConcurrencyPolicy.availableMemory(meminfo, free, 4L << 30));
        // Fall back to the JVM's figure when the kernel gives none.
        assertEquals(free, ExrConcurrencyPolicy.availableMemory(meminfo.subList(0, 2), free, total));
        assertEquals(free, ExrConcurrencyPolicy.availableMemory(List.of("MemAvailable: ?"), free, total));
    }

    private static ExrConcurrencyPolicy plan(int processors, int ceiling, long free) {
        return ExrConcurrencyPolicy.calculate(1920,1080,false,ExrCompression.ZIP,ceiling,50,processors,free);
    }

    @Test void outOfOrderWorkersReleaseFramesBeforeOrderedPublication() throws Exception {
        var first = new CountDownLatch(1);
        try (var output = writer(3, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException {
                if (frame.id() == 0) await(first);
                return super.encode(frame);
            }
        })) {
            try {
                for (int i = 0; i < 5; i++) output.submit(frame(i));
                until(() -> output.encoded() == 4);
                assertEquals(0, output.written());
                assertFalse(Files.exists(dir.resolve("0001.exr")));
                assertEquals(1, pool.borrowedCount());
                assertTrue(output.peakActive() >= 2);
            } finally { first.countDown(); }
            for (int i = 5; i < 200; i++) output.submit(frame(i));
            output.finish();
            output.finish();
            assertEquals(200, output.written());
            assertEquals(200, output.encoded());
            assertTrue(output.peak() <= 5);
            for (int i = 0; i < 200; i++)
                assertEquals(Integer.toString(i), Files.readString(dir.resolve("%04d.exr".formatted(i))));
        }
        checkClean(3);
    }

    @Test void cancelDuringDrainKeepsOnlyPublishedPrefix() throws Exception {
        var unblock = new CountDownLatch(1);
        var output = writer(2, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException {
                if (frame.id() == 1) await(unblock);
                return super.encode(frame);
            }
        });
        try {
            for (int i = 0; i < 4; i++) output.submit(frame(i));
            until(() -> output.encoded() == 3 && output.written() == 1);
            cancelled.set(true);
            assertThrows(CancellationException.class, output::finish);
            assertEquals(1, pool.borrowedCount());
        } finally {
            unblock.countDown();
            output.close();
            output.close();
        }
        assertTrue(Files.exists(dir.resolve("0000.exr")));
        assertFalse(Files.exists(dir.resolve("0001.exr")));
        assertFalse(Files.exists(dir.resolve("0002.exr")));
        checkClean(2);
    }

    @Test void failedStartupWriteAndPublicationDoNotPoisonNextJob() throws Exception {
        var opened = new AtomicInteger();
        try (var output = writer(3, () -> {
            if (opened.incrementAndGet() == 2) throw new IOException("init");
            return new TestEncoder();
        })) {
            assertEquals("init", assertThrows(IllegalStateException.class, output::finish).getCause().getMessage());
        }
        checkClean(2);
        try (var output = writer(2, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException { throw new IOException("disk full"); }
        })) {
            var failure = assertThrows(ExportFailedException.class, () -> { output.submit(frame(0)); output.finish(); });
            assertEquals("disk full", failure.getCause().getMessage());
        }
        checkClean(4);
        var target = Files.createDirectory(dir.resolve("0000.exr"));
        Files.createFile(target.resolve("occupied"));
        try (var output = writer(1, TestEncoder::new)) {
            assertThrows(IllegalStateException.class, () -> { output.submit(frame(0)); output.finish(); });
            assertEquals(0, output.written());
        }
        checkClean(5);
        Files.delete(target.resolve("occupied"));
        Files.delete(target);
        try (var output = writer(1, TestEncoder::new)) {
            output.submit(frame(0));
            assertThrows(IllegalStateException.class, () -> output.submit(frame(0)));
            output.finish();
            assertEquals(1, output.written());
        }
        checkClean(6);
    }

    @Test void fullWindowCancellationReleasesQueuedAndRejectedFrames() throws Exception {
        var entered = new CountDownLatch(1);
        var leave = new CountDownLatch(1);
        var output = new ParallelExrWriter(1, 3, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException {
                entered.countDown();
                await(leave);
                return super.encode(frame);
            }
        }, () -> cancelled.set(true), cancelled::get, TimeUnit.SECONDS.toNanos(5));
        try {
            for (int i = 0; i < 3; i++) output.submit(frame(i));
            await(entered);
            assertThrows(CancellationException.class, () -> output.submit(frame(3)));
            assertEquals(3, pool.borrowedCount());
        } finally {
            leave.countDown();
            output.close();
        }
        checkClean(1);
        assertEquals(0, output.written());
        cancelled.set(false);
        try (var retry = writer(1, TestEncoder::new)) {
            retry.submit(frame(0));
            retry.finish();
            assertEquals(1, retry.written());
        }
        checkClean(2);
    }

    @Test void stalledNativeCallRetainsOwnershipAndBlocksNextSession() throws Exception {
        var entered = new CountDownLatch(1);
        var leave = new CountDownLatch(1);
        var output = new ParallelExrWriter(1, 3, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException {
                entered.countDown();
                await(leave);
                return super.encode(frame);
            }
        }, () -> {}, cancelled::get, 0);
        try {
            for (int i = 0; i < 3; i++) output.submit(frame(i));
            await(entered);
            assertThrows(IllegalStateException.class, output::finish);
            assertThrows(IllegalStateException.class, output::close);
            assertEquals(1, pool.borrowedCount());
            assertEquals(0, closed.get());
            assertThrows(IllegalStateException.class, () -> writer(1, TestEncoder::new));
        } finally {
            leave.countDown();
            until(output::terminated);
        }
        checkClean(1);
        assertFalse(Files.exists(dir.resolve("0000.exr")));
    }

    @Test void cancellationCleansCompletedFilesWhileAnotherWorkerIsStalled() throws Exception {
        var entered = new CountDownLatch(1);
        var leave = new CountDownLatch(1);
        var output = new ParallelExrWriter(2, 4, () -> new TestEncoder() {
            @Override public Pending encode(ExportFrame frame) throws IOException {
                if (frame.id() == 0) { entered.countDown(); await(leave); }
                return super.encode(frame);
            }
        }, () -> {}, cancelled::get, TimeUnit.MILLISECONDS.toNanos(50));
        try {
            output.submit(frame(0));
            await(entered);
            for (int i = 1; i < 4; i++) output.submit(frame(i));
            until(() -> output.encoded() == 3);
            assertThrows(IllegalStateException.class, output::close);
            try (var files = Files.list(dir)) {
                assertFalse(files.anyMatch(p -> p.toString().endsWith(".tmp")));
            }
            assertEquals(1, pool.borrowedCount());
        } finally {
            leave.countDown();
            until(output::terminated);
        }
        checkClean(2);
    }

    @Test void blockedPublicationDoesNotPreventOtherEncodersOrCancellationCleanup() throws Exception {
        var entered = new CountDownLatch(1);
        var leave = new CountDownLatch(1);
        var output = new ParallelExrWriter(2, 4, TestEncoder::new, () -> {}, cancelled::get,
                TimeUnit.MILLISECONDS.toNanos(100), pending -> {
                    entered.countDown();
                    await(leave);
                    pending.publish();
                });
        try {
            output.submit(frame(0));
            await(entered);
            for (int i = 1; i < 4; i++) output.submit(frame(i));
            until(() -> output.encoded() == 4);
            assertEquals(0, pool.borrowedCount());
            cancelled.set(true);
            assertThrows(IllegalStateException.class, output::close);
            try (var files = Files.list(dir)) {
                assertEquals(1, files.filter(p -> p.toString().endsWith(".tmp")).count());
            }
            assertThrows(IllegalStateException.class, () -> writer(1, TestEncoder::new));
        } finally {
            leave.countDown();
            until(output::terminated);
            cancelled.set(false);
        }
        assertEquals(1, output.written());
        assertTrue(Files.exists(dir.resolve("0000.exr")));
        assertFalse(Files.exists(dir.resolve("0001.exr")));
        checkClean(2);
        try (var next = writer(1, TestEncoder::new)) {
            next.submit(frame(0));
            next.finish();
        }
        checkClean(3);
    }
}
