package com.rethinkqaq.flashbackexportextras.integration;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class ReadbackDrainTest {
    @Test void progressExtendsDeadlineUntilAllFramesComplete() {
        var remaining = new AtomicInteger(3);
        var ticks = new AtomicLong();
        ReadbackDrain.run(() -> remaining.get() == 0, remaining::get, () -> false,
                () -> { if (ticks.get() % 2 == 1) remaining.decrementAndGet(); },
                () -> {}, ticks::incrementAndGet, ticks::get, 3);
        assertEquals(0, remaining.get());
    }

    @Test void stalledReadbackTimesOutAndCancellationStopsPolling() {
        var ticks = new AtomicLong();
        var failure = assertThrows(IllegalStateException.class, () -> ReadbackDrain.run(
                () -> false, () -> 2, () -> false, () -> {}, () -> {},
                ticks::incrementAndGet, ticks::get, 3));
        assertTrue(failure.getMessage().contains("2 frames pending"));
        var cancelled = new AtomicBoolean();
        var polls = new AtomicInteger();
        assertThrows(CancellationException.class, () -> ReadbackDrain.run(
                () -> false, () -> 1, cancelled::get, polls::incrementAndGet,
                () -> cancelled.set(true), () -> {}, System::nanoTime, 1_000_000_000));
        assertEquals(1, polls.get());
    }
}
