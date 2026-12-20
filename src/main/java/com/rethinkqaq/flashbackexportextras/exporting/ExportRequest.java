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
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.io.IOException;

/** No references to mutable UI state or replay objects. */
public record ExportRequest(Path output, int width, int height, double fps, int start, int end,
                            Options options) {
    public record Options(ExportMode mode, String name, ExrCompression compression,
                          boolean linearDepth, boolean sceneLinear, boolean transparent,
                          int peakNits, int paperWhiteNits, boolean camera, CameraPathExporter.Format format,
                          boolean relative, int exrMaxThreads) {
        public Options {
            exrMaxThreads = Math.clamp(exrMaxThreads, 0, 8);
        }

        public Options(ExportMode mode, String name, ExrCompression compression,
                       boolean linearDepth, boolean sceneLinear, boolean transparent,
                       int peakNits, int paperWhiteNits, boolean camera, CameraPathExporter.Format format,
                       boolean relative) {
            this(mode, name, compression, linearDepth, sceneLinear, transparent,
                    peakNits, paperWhiteNits, camera, format, relative, 0);
        }

        /** Resolve saved HDR preferences for this job without rewriting the user's configuration. */
        public Options forRuntime(boolean hdrAvailable) {
            if (hdrAvailable || (mode != ExportMode.HDR10 && !sceneLinear)) return this;
            return new Options(mode == ExportMode.HDR10 ? ExportMode.VIDEO : mode, name, compression,
                    linearDepth, false, transparent, peakNits, paperWhiteNits, camera, format, relative, exrMaxThreads);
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
