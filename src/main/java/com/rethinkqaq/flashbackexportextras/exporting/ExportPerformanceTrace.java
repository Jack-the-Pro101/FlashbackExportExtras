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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;

/** Low-frequency diagnostics for locating export pipeline stalls. */
public final class ExportPerformanceTrace {
    private static final int SAMPLE_INTERVAL = 30;

    private ExportPerformanceTrace() {}

    public static boolean sample(long frameId) {
        return frameId < 3 || frameId % SAMPLE_INTERVAL == 0;
    }

    public static void tinyExr(long frameId, long nativeWriteNanos, long fileSizeBytes,
                               int compressionType, String path) {
        if (!sample(frameId)) return;
        FlashbackExportExtras.LOGGER.info(
                "TinyEXR write frame {}: thread={}, durationMs={}, sizeBytes={}, compression={}, path={}",
                frameId, Thread.currentThread().getName(), nanosToMillis(nativeWriteNanos),
                fileSizeBytes, compressionType, path);
    }

    private static long nanosToMillis(long nanos) {
        return nanos / 1_000_000L;
    }
}
