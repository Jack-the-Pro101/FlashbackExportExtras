package com.rethinkqaq.flashbackexportextras.integration;

import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** Runs a bounded drain on the render thread and resets the deadline on progress. */
public final class ReadbackDrain {
    public static void run(BooleanSupplier empty, IntSupplier pending, BooleanSupplier cancelled,
                    Runnable poll, Runnable pump, Runnable pause, LongSupplier clock, long timeout) {
        int previous = pending.getAsInt();
        long progress = clock.getAsLong();
        while (!empty.getAsBoolean()) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            poll.run();
            int remaining = pending.getAsInt();
            if (remaining < previous) {
                previous = remaining;
                progress = clock.getAsLong();
            }
            if (empty.getAsBoolean()) return;
            if (clock.getAsLong() - progress >= timeout)
                throw new com.rethinkqaq.flashbackexportextras.exporting.ExportFailedException("GPU color readback stalled with " + remaining + " frames pending");
            pump.run();
            pause.run();
        }
    }
    private ReadbackDrain() {}
}
