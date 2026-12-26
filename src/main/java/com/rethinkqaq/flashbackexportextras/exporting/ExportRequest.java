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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.*;
import java.nio.file.Path;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.Map;

/** No references to mutable UI state or replay objects. */
public record ExportRequest(Path output, int width, int height, double fps, int start, int end,
                            Options options) {
    public record Options(ExportMode mode, String name, ExrCompression compression,
                          boolean linearDepth, ExrColorEncoding color, boolean transparent,
                          int peakNits, int paperWhiteNits, int bits,
                          Map<HdrEncoding.Family, RateControl> rates, String preset, boolean camera,
                          CameraPathExporter.Format format, boolean relative, int exrMaxThreads,
                          int exrMemoryPercent) {
        public Options {
            exrMaxThreads = Math.clamp(exrMaxThreads, 0, 8);
            exrMemoryPercent = Math.clamp(exrMemoryPercent, FlashbackExportExtrasConfig.MIN_EXR_MEMORY_PERCENT,
                    FlashbackExportExtrasConfig.MAX_EXR_MEMORY_PERCENT);
        }

        public Options(ExportMode mode, String name, ExrCompression compression,
                       boolean linearDepth, ExrColorEncoding color, boolean transparent,
                       int peakNits, int paperWhiteNits, int bits,
                       Map<HdrEncoding.Family, RateControl> rates, String preset, boolean camera,
                       CameraPathExporter.Format format, boolean relative) {
            this(mode, name, compression, linearDepth, color, transparent, peakNits, paperWhiteNits, bits,
                    rates, preset, camera, format, relative, 0,
                    FlashbackExportExtrasConfig.DEFAULT_EXR_MEMORY_PERCENT);
        }

        /** Every HDR EXR encoding starts from the scene-linear capture. */
        public boolean sceneLinear() { return color != ExrColorEncoding.SDR; }

        /** Resolve saved HDR preferences for this job without rewriting the user's configuration. */
        public Options forRuntime(boolean hdrAvailable) {
            if (hdrAvailable || (!mode.isHdrVideo() && !sceneLinear())) return this;
            return new Options(mode.isHdrVideo() ? ExportMode.VIDEO : mode, name, compression, linearDepth,
                    ExrColorEncoding.SDR, transparent, peakNits, paperWhiteNits, bits, rates, preset, camera,
                    format, relative, exrMaxThreads, exrMemoryPercent);
        }
    }

    public ExportRequest {
        if (width <= 0 || height <= 0 || !Double.isFinite(fps) || fps <= 0 || end < start)
            throw new IllegalArgumentException("Invalid export dimensions or time range");
        output = output.toAbsolutePath().normalize();
    }

    /** Reserve the sequence directory when the queued job actually starts. */
    public ExportRequest reserveExrDirectory() throws IOException {
        if (options.mode() != ExportMode.EXR) return this;
        Path parent = output.getParent();
        String base = output.getFileName().toString();
        for (long index = 1; index > 0; index++) {
            Path candidate = index == 1 ? output : parent.resolve(base + "_" + index);
            try {
                Files.createDirectory(candidate);
                return new ExportRequest(candidate, width, height, fps, start, end, options);
            } catch (FileAlreadyExistsException ignored) {
                // Another export or an existing file owns this name.
            }
        }
        throw new IOException("No available EXR output name for " + output);
    }
}
