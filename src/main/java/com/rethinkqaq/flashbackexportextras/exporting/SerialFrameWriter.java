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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Single producer, single owner of all codec state, no shared stop sentinels. */
public final class SerialFrameWriter<T> implements AutoCloseable {
    public interface Factory<T> { FrameWriter<T> open() throws IOException; }
    private static final long STALL_NANOS = TimeUnit.SECONDS.toNanos(120);
    private final ArrayBlockingQueue<T> queue;
    private final Consumer<T> release;
    private final Thread worker;
    private final Runnable pump;
    private final BooleanSupplier cancelled;
    private volatile boolean draining, aborted;
    private volatile Throwable failure;
    private volatile long written;
    private int peak;

    public SerialFrameWriter(String name, int capacity, Factory<T> factory, Consumer<T> release,
                             Runnable pump, BooleanSupplier cancelled) {
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.release = release;
        this.pump = pump;
        this.cancelled = cancelled;
        worker = new Thread(() -> run(factory), name);
        worker.setDaemon(true);
        worker.start();
    }

    private void run(Factory<T> factory) {
        try (FrameWriter<T> writer = factory.open()) {
            while (!aborted && !cancelled.getAsBoolean()) {
                if (draining && queue.isEmpty()) {
                    writer.finish();
                    return;
                }
                T next = queue.poll(20, TimeUnit.MILLISECONDS);
                if (next == null) continue;
                try {
                    if (!aborted && !cancelled.getAsBoolean()) {
                        writer.write(next);
                        written++;
                    }
                } finally {
                    release.accept(next);
                }
            }
        } catch (Throwable t) {
            failure = t;
        }
    }

    public long written() { return written; }
    public int peak() { return peak; }

    public void check() {
        if (failure != null) throw new ExportFailedException("Output worker failed", failure);
        if (aborted || cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
    }

    public void submit(T frame) {
        boolean owned = true;
        try {
            if (draining) throw new IllegalStateException("Writer already finished");
            long start = System.nanoTime();
            while (true) {
                check();
                if (queue.offer(frame)) {
                    owned = false;
                    peak = Math.max(peak, queue.size());
                    return;
                }
                waitStep(start);
            }
        } finally {
            if (owned) release.accept(frame);
        }
    }

    public void waitStep(long start) { waitStep(start, STALL_NANOS); }

    private void waitStep(long start, long stallNanos) {
        check();
        pump.run();
        check();
        if (System.nanoTime() - start > stallNanos)
            throw new ExportFailedException("Output worker stalled");
        java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Interrupted during export");
    }

    public void finish() { finish(STALL_NANOS, () -> {}); }

    /** Codecs may need longer than one frame wait to drain. Cancellation still ends the wait. */
    public void finish(long stallNanos, Runnable progress) {
        draining = true;
        long start = System.nanoTime();
        while (worker.isAlive()) {
            waitStep(start, stallNanos);
            progress.run();
        }
        check();
    }

    /** The worker always owns its current frame and native resources until write returns. */
    @Override public void close() {
        aborted = true;
        T pending;
        while ((pending = queue.poll()) != null) release.accept(pending);
    }
}
