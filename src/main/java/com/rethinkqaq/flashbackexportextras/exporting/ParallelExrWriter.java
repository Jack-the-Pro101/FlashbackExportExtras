package com.rethinkqaq.flashbackexportextras.exporting;

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;
import com.rethinkqaq.flashbackexportextras.exporting.MultiLayerExrWriter.Pending;

import java.io.IOException;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/** One render-thread producer, worker-local native encoders and a bounded ordered publication window. */
public final class ParallelExrWriter implements AutoCloseable {
    interface Encoder extends AutoCloseable {
        Pending encode(ExportFrame frame) throws IOException;
        @Override void close();
    }
    interface Factory { Encoder open() throws IOException; }
    interface Publisher { void publish(Pending pending) throws IOException; }

    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(120);
    private static Thread[] previous;
    private final Thread[] workers;
    private final ArrayBlockingQueue<ExportFrame> queue;
    private final HashMap<Long, Pending> ready = new HashMap<>();
    private final ReentrantLock readyLock = new ReentrantLock();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger peakActive = new AtomicInteger();
    private final AtomicInteger remaining;
    private final CountDownLatch initialized;
    private final Runnable pump;
    private final BooleanSupplier cancelled;
    private final long timeout;
    private final int capacity;
    private final Publisher publisher;
    private boolean publishing;
    private volatile boolean draining, aborted;
    private boolean closed, finished, timedOut;
    private long submitted;
    private int peakQueue;
    private volatile long published, encoded, totalNanos, maxNanos;
    private volatile long progress = System.nanoTime();

    public ParallelExrWriter(ExportRequest request, ExrColorEncoding encoding, ExrConcurrencyPolicy plan,
                             Runnable pump, BooleanSupplier cancelled) {
        this(plan.workers(), plan.capacity(), () -> new MultiLayerExrWriter(
                request.output(), request.width(), request.height(), request.options().linearDepth(), encoding,
                request.options().transparent(), request.options().compression()), pump, cancelled, TIMEOUT);
    }

    ParallelExrWriter(int count, int capacity, Factory factory, Runnable pump,
                      BooleanSupplier cancelled, long timeout) {
        this(count, capacity, factory, pump, cancelled, timeout, Pending::publish);
    }

    ParallelExrWriter(int count, int capacity, Factory factory, Runnable pump,
                      BooleanSupplier cancelled, long timeout, Publisher publisher) {
        if (count < 1 || count > capacity || capacity > 10) throw new IllegalArgumentException("Invalid EXR capacity");
        this.capacity = capacity;
        this.publisher = publisher;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.pump = pump;
        this.cancelled = cancelled;
        this.timeout = timeout;
        this.workers = new Thread[count];
        this.remaining = new AtomicInteger(count);
        this.initialized = new CountDownLatch(count);
        for (int i = 0; i < count; i++) {
            workers[i] = new Thread(() -> run(factory), "flashbackexportextras-exr-" + (i + 1));
            workers[i].setDaemon(true);
        }
        // A timed-out native call still owns its buffers. Never overlap it with a new session.
        synchronized (ParallelExrWriter.class) {
            if (previous != null && alive(previous))
                throw new ExportFailedException("Previous EXR workers are still running");
            previous = workers;
            int started = 0;
            try {
                for (Thread thread : workers) {
                    thread.start();
                    started++;
                }
            } catch (RuntimeException | Error startFailure) {
                fail(startFailure);
                for (int i = started; i < count; i++) initialized.countDown();
                remaining.addAndGet(started - count);
                throw startFailure;
            }
        }
    }

    private static boolean alive(Thread[] group) {
        for (Thread thread : group) if (thread.isAlive()) return true;
        return false;
    }

    private boolean stopping() {
        return aborted || failure.get() != null || cancelled.getAsBoolean();
    }

    private void fail(Throwable cause) {
        if (!failure.compareAndSet(null, cause) && failure.get() != cause)
            failure.get().addSuppressed(cause);
    }

    private void run(Factory factory) {
        try (Encoder encoder = factory.open()) {
            initialized.countDown();
            while (!stopping() && !initialized.await(10, TimeUnit.MILLISECONDS)) {
                // No file may be published until every encoder has initialized.
            }
            while (!stopping()) {
                if (draining && queue.isEmpty()) break;
                ExportFrame frame = queue.poll(10, TimeUnit.MILLISECONDS);
                if (frame != null) encode(encoder, frame);
            }
        } catch (Throwable error) {
            fail(error);
        } finally {
            if (remaining.decrementAndGet() == 0) {
                discardQueue();
                discardReady();
            }
        }
    }

    private void encode(Encoder encoder, ExportFrame frame) throws IOException {
        long start = System.nanoTime();
        Pending pending = null;
        try {
            try (frame) {
                if (stopping()) return;
                peakActive.accumulateAndGet(active.incrementAndGet(), Math::max);
                try {
                    pending = encoder.encode(frame);
                } finally {
                    active.decrementAndGet();
                }
            }
            long elapsed = System.nanoTime() - start;
            boolean publishNow = false;
            // The publication window contains paths only. No frame waits here for its predecessor.
            readyLock.lock();
            try {
                if (stopping()) return;
                if (pending.id() != frame.id() || pending.id() < published
                        || ready.putIfAbsent(pending.id(), pending) != null)
                    throw new IOException("Invalid EXR completion " + pending.id());
                pending = null;
                totalNanos += elapsed;
                maxNanos = Math.max(maxNanos, elapsed);
                encoded++;
                progress = System.nanoTime();
                if (!publishing && ready.containsKey(published)) {
                    publishing = true;
                    publishNow = true;
                }
            } finally { readyLock.unlock(); }
            if (publishNow) publishReady();
        } catch (Throwable error) {
            fail(error);
            throw error;
        } finally {
            if (pending != null) discard(pending);
        }
    }

    /** Only the elected worker publishes; file operations never hold the state lock. */
    private void publishReady() throws IOException {
        try {
            while (true) {
                Pending next;
                readyLock.lock();
                try {
                    if (stopping() || (next = ready.remove(published)) == null) {
                        publishing = false;
                        return;
                    }
                } finally { readyLock.unlock(); }
                try {
                    if (stopping()) return;
                    publisher.publish(next);
                    published++;
                    progress = System.nanoTime();
                } finally {
                    // A successful publish has already moved the temporary file.
                    discard(next);
                }
            }
        } catch (IOException | RuntimeException | Error error) {
            fail(error);
            readyLock.lock();
            try { publishing = false; }
            finally { readyLock.unlock(); }
            throw error;
        }
    }

    private void discard(Pending pending) {
        try { pending.close(); }
        catch (IOException | RuntimeException error) { fail(error); }
    }

    private void discardQueue() {
        ExportFrame frame;
        while ((frame = queue.poll()) != null) frame.close();
    }

    private void discardReady() {
        ArrayList<Pending> discarded;
        readyLock.lock();
        try {
            discarded = new ArrayList<>(ready.values());
            ready.clear();
        } finally { readyLock.unlock(); }
        for (Pending pending : discarded) discard(pending);
    }

    public long written() { return published; }
    public Throwable failure() { return failure.get(); }
    public long encoded() { return encoded; }
    public int peak() { return peakQueue; }
    public int peakActive() { return peakActive.get(); }
    public long avgMs() { return encoded == 0 ? 0 : totalNanos / encoded / 1_000_000; }
    public long maxMs() { return maxNanos / 1_000_000; }
    public boolean terminated() { return !alive(workers); }

    public void check() {
        Throwable error = failure.get();
        if (error != null) throw new ExportFailedException("EXR encoding failed at published frame count " + published, error);
        if (aborted || cancelled.getAsBoolean()) throw new CancellationException();
    }

    /** Takes ownership even on rejection. Called only by the producer. */
    public void submit(ExportFrame frame) {
        boolean accepted = false;
        try {
            check();
            if (draining || closed || frame.id() != submitted)
                throw new IllegalStateException("Unexpected EXR submission " + frame.id() + " at " + submitted);
            long start = System.nanoTime();
            while (submitted - published >= capacity) waitStep(start);
            if (!queue.offer(frame)) throw new IllegalStateException("EXR queue exceeded admission limit");
            accepted = true;
            submitted++;
            peakQueue = Math.max(peakQueue, queue.size());
            check();
        } finally {
            if (!accepted) frame.close();
        }
    }

    private boolean stalled(long start) {
        long now = System.nanoTime();
        return now - start >= timeout && now - progress >= timeout;
    }

    public void waitStep(long start) {
        check();
        pump.run();
        check();
        if (stalled(start)) {
            timedOut = true;
            fail(new ExportFailedException("EXR output stalled: submitted=" + submitted
                    + ", encoded=" + encoded + ", published=" + published));
            check();
        }
        LockSupport.parkNanos(5_000_000L);
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Interrupted during EXR export");
    }

    public void finish() {
        if (finished) return;
        draining = true;
        long start = System.nanoTime();
        while (!terminated()) waitStep(start);
        check();
        if (submitted != encoded || submitted != published || !queue.isEmpty() || !ready.isEmpty())
            throw new IllegalStateException("Incomplete EXR sequence: submitted=" + submitted
                    + ", encoded=" + encoded + ", published=" + published);
        finished = true;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        aborted = true;
        discardQueue();
        discardReady();
        long start = System.nanoTime();
        boolean interrupted = Thread.interrupted();
        RuntimeException pumpFailure = null;
        try {
            while (!terminated()) {
                if (timedOut || stalled(start))
                    throw new ExportFailedException("EXR shutdown stalled. Native encoders still own their buffers", failure.get());
                if (pumpFailure == null) {
                    try { pump.run(); }
                    catch (RuntimeException error) { pumpFailure = error; }
                }
                LockSupport.parkNanos(5_000_000L);
                interrupted |= Thread.interrupted();
            }
            discardQueue();
            synchronized (ParallelExrWriter.class) {
                if (previous == workers) previous = null;
            }
            if (pumpFailure != null) throw pumpFailure;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
