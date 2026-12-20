package com.rethinkqaq.flashbackexportextras.exporting;

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrCompression;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

/** Fixed for one export. Native scratch space is an estimate, not a JVM heap limit. */
public record ExrConcurrencyPolicy(int workers, int capacity, int processors, long freeBytes,
                                   long workerBytes, long encoderBudget, long frameBytes,
                                   Map<String, Integer> limits) {
    private static final long MIB = 1L << 20;

    public static ExrConcurrencyPolicy forJob(ExportRequest request, boolean linear) {
        return calculate(request.width(), request.height(), linear, request.options().compression(),
                request.options().exrMaxThreads(), Runtime.getRuntime().availableProcessors(), freeMemory());
    }

    private static long freeMemory() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
                return os.getFreeMemorySize();
        } catch (UnsupportedOperationException | SecurityException | LinkageError unavailable) {
            // A stripped runtime may not include jdk.management.
        }
        return -1;
    }

    static ExrConcurrencyPolicy calculate(int width, int height, boolean linear, ExrCompression compression,
                                          int ceiling, int processors, long freeBytes) {
        if (width < 1 || height < 1 || processors < 1) throw new IllegalArgumentException("Invalid EXR parameters");
        long pixels = Math.multiplyExact((long) width, height);
        // Both the depth view and the source color must be addressable as Java buffers.
        Math.toIntExact(Math.multiplyExact(pixels, linear ? 8 : 4));
        long frame = pixels * (linear ? 12 : 8);
        long worker = pixels * 60 + 4 * MIB;
        long budget = freeBytes < 0 ? 512 * MIB :
                Math.clamp((freeBytes - FrameBufferPool.BUDGET) / 4, 0L, 1024 * MIB);
        if (freeBytes >= 0 && freeBytes < frame + worker)
            throw new IllegalStateException("Insufficient physical memory for one EXR frame: need approximately "
                    + (frame + worker) + " bytes, available " + freeBytes);

        int slots = Math.clamp(FrameBufferPool.BUDGET / frame, 1, 10);
        var limits = new LinkedHashMap<String, Integer>();
        limits.put("cpu", Math.clamp(processors - 2, 1, 8));
        limits.put("pixels", pixels <= 1920 * 1080 ? 8 : pixels <= 2560 * 1440 ? 6 :
                pixels <= 3840 * 2160 ? 4 : pixels <= 7680 * 4320 ? 2 : 1);
        limits.put("memory", Math.clamp(budget / worker, 1, 8));
        limits.put("frames", slots);
        limits.put("config", ceiling <= 0 ? 8 : Math.min(8, ceiling));
        limits.put("compression", compression == ExrCompression.NONE ? 2 : 8);
        int workers = java.util.Collections.min(limits.values());
        int capacity = Math.min(slots, workers + 2);
        if (freeBytes >= 0) capacity = Math.clamp((freeBytes - workers * worker) / frame, 1, capacity);
        return new ExrConcurrencyPolicy(workers, capacity, processors, freeBytes,
                worker, budget, frame, Map.copyOf(limits));
    }
}
