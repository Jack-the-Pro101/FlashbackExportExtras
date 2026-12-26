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

/**
 * Frame-local state for the optional Iris depth source.
 *
 * <p>This class intentionally contains no Iris classes.  The optional Mixin
 * only uses it to announce that a shaderpack pipeline is active. The export
 * path always captures the final Minecraft main render target before its
 * world-depth clear, because Iris' earlier {@code depthtex2} snapshot is not
 * a complete scene depth source.</p>
 */
public final class IrisDepthCaptureState {
    private static volatile boolean shaderPackPipelineActive;

    private IrisDepthCaptureState() {}

    public static void beginRenderFrame() {
        shaderPackPipelineActive = false;
    }

    public static void markShaderPackPipelineActive() {
        if (DepthCaptureState.active) shaderPackPipelineActive = true;
    }

    public static boolean isShaderPackPipelineActive() {
        return shaderPackPipelineActive;
    }

    public static void reset() {
        shaderPackPipelineActive = false;
    }
}
