package com.rethinkqaq.flashbackexportextras.exporting;

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrCompression;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Fixed for one export. Native scratch space is an estimate, not a JVM heap limit. */
public record ExrConcurrencyPolicy(int workers, int capacity, int processors, long freeBytes,
                                   long workerBytes, long encoderBudget, long frameBytes,
                                   Map<String, Integer> limits) {
    private static final long MIB = 1L << 20;

    public static ExrConcurrencyPolicy forJob(ExportRequest request, boolean linear) {
        return calculate(request.width(), request.height(), linear, request.options().compression(),
                request.options().exrMaxThreads(), request.options().exrMemoryPercent(),
                Runtime.getRuntime().availableProcessors(), freeMemory());
    }

    /** Workers this job could use if memory were plentiful. */
    public int workersWithoutMemoryLimit() {
        return limits.entrySet().stream().filter(limit -> !limit.getKey().equals("memory"))
                .mapToInt(Map.Entry::getValue).min().orElse(workers);
    }

    /** Memory available to new work, in bytes, or -1 if unknown. */
    public static long freeMemory() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
                return availableMemory(os.getFreeMemorySize(), os.getTotalMemorySize());
        } catch (UnsupportedOperationException | SecurityException | LinkageError unavailable) {
            // A stripped runtime may not include jdk.management.
        }
        return -1;
    }

    /**
     * Changed from the original mod, which uses the JVM's figure everywhere. On Linux that figure leaves out
     * the file cache, which the kernel frees on demand, so exports got too few workers or were refused.
     */
    private static long availableMemory(long free, long total) {
        Path meminfo = Path.of("/proc/meminfo");
        if (!Files.isReadable(meminfo)) return free;
        try {
            return availableMemory(Files.readAllLines(meminfo), free, total);
        } catch (IOException unreadable) {
            return free;
        }
    }

    static long availableMemory(List<String> meminfo, long free, long total) {
        long hostTotal = -1, available = -1;
        for (String line : meminfo) {
            if (line.startsWith("MemTotal:")) hostTotal = bytes(line);
            else if (line.startsWith("MemAvailable:")) available = bytes(line);
        }
        // Inside a memory-limited container the JVM reports the container, and meminfo still reports the host.
        return total < hostTotal ? free : Math.max(free, available);
    }

    /** Parses a line such as "MemAvailable:    8280032 kB". */
    private static long bytes(String line) {
        try {
            return Long.parseLong(line.replaceAll("\\D", "")) << 10;
        } catch (NumberFormatException unexpected) {
            return -1;
        }
    }

    /**
     * Changed from the original mod, which always gives the encoders 25% of the memory and at most 1 GiB.
     * The share is an export option here. The other limits still bound the number of workers.
     */
    public static ExrConcurrencyPolicy calculate(int width, int height, boolean linear, ExrCompression compression,
                                                 int ceiling, int memoryPercent, int processors, long freeBytes) {
        if (width < 1 || height < 1 || processors < 1) throw new IllegalArgumentException("Invalid EXR parameters");
        long pixels = Math.multiplyExact((long) width, height);
        // Both the depth view and the source color must be addressable as Java buffers.
        Math.toIntExact(Math.multiplyExact(pixels, linear ? 8 : 4));
        long frame = pixels * (linear ? 12 : 8);
        long worker = pixels * 60 + 4 * MIB;
        long budget = freeBytes < 0 ? 512 * MIB :
                Math.max(0, freeBytes - FrameBufferPool.BUDGET) / 100 * memoryPercent;
        if (freeBytes >= 0 && freeBytes < frame + worker)
            throw new ExportFailedException("Insufficient physical memory for one EXR frame: need approximately "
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
