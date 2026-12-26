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

import java.nio.FloatBuffer;

/**
 * Shared mutable state for depth capture and camera recording.
 * Written by MixinGameRenderer, read by MixinExportJob.
 * Lives outside the mixin class to satisfy Mixin's field visibility rules.
 *
 * Also manages a small pool of FloatBuffers to avoid per-frame
 * native allocation overhead during depth readback.
 */
public class DepthCaptureState {

    /** Whether depth capture is active for the current export. */
    public static volatile boolean active = false;

    /** Render target dimensions for depth readback. */
    public static int width, height;

    /** FOV captured from GameRenderer.getProjectionMatrix (degrees). */
    public static volatile float fovDegrees = 70.0f;

    /**
     * Target FOV set by the keyframe interpolation system.
     * Updated by MixinFOVKeyframe whenever a FOV keyframe is evaluated.
     * This is the "desired" FOV at the current server tick, before
     * client-frame interpolation.
     */
    public static volatile float keyframeTargetFov = 70.0f;

    /** Camera position captured after renderLevel (MC world space). */
    public static volatile double camX, camY, camZ;

    /** Camera rotation captured after renderLevel (MC degrees). */
    public static volatile float camYaw, camPitch;

    private static final FrameIndexedQueue<DepthFrame> DEPTH_QUEUE = new FrameIndexedQueue<>(
            "depth", frame -> frame.frameId, frame -> releaseBuffer(frame.data));
    private static long nextExportFrameId;

    /** Frame reserved before rendering and waiting for the world-depth clear hook. */
    private static long pendingCaptureFrameId = -1L;
    private static long submittedCaptureFrameId = -1L;

    public static void beginRenderFrame() {
        IrisDepthCaptureState.beginRenderFrame();
    }

    // === Buffer pool for readback copies ===
    private static volatile FrameBufferPool pool;

    public static void begin(FrameBufferPool buffers) {
        pool = buffers;
        active = true;
    }

    public static FloatBuffer acquireBuffer() { return pool.acquire(); }

    public static void releaseBuffer(FloatBuffer data) {
        FrameBufferPool current = pool;
        if (current != null && data != null) current.release(data);
    }

    public static synchronized long nextExportFrameId() {
        return nextExportFrameId++;
    }

    /** Reserves the next frame before Flashback starts rendering it. */
    public static synchronized long reserveExportFrameId() {
        if (pendingCaptureFrameId >= 0L) {
            throw new IllegalStateException("Depth capture frame " + pendingCaptureFrameId
                    + " was not submitted before the next frame was reserved");
        }
        pendingCaptureFrameId = nextExportFrameId++;
        submittedCaptureFrameId = -1L;
        return pendingCaptureFrameId;
    }

    public static synchronized long pendingCaptureFrameId() {
        return pendingCaptureFrameId;
    }

    public static synchronized void markCaptureSubmitted(long frameId) {
        if (pendingCaptureFrameId != frameId) {
            throw new IllegalStateException("Depth capture submitted for frame " + frameId
                    + " while waiting for " + pendingCaptureFrameId);
        }
        pendingCaptureFrameId = -1L;
        submittedCaptureFrameId = frameId;
    }

    public static synchronized boolean wasCaptureSubmitted(long frameId) {
        return submittedCaptureFrameId == frameId;
    }

    public static synchronized long submittedCaptureFrameId() {
        return submittedCaptureFrameId;
    }

    public static synchronized void failPendingCapture(Throwable failure) {
        if (pendingCaptureFrameId >= 0L) {
            DEPTH_QUEUE.fail(new IllegalStateException(
                    "Depth capture was not submitted for frame " + pendingCaptureFrameId, failure));
            pendingCaptureFrameId = -1L;
            submittedCaptureFrameId = -1L;
        }
    }

    public enum Encoding {
        STANDARD_NDC,
        REVERSED_NDC,
        LINEAR_WORLD_METERS
    }

    public static final class DepthFrame {
        public final long frameId;
        public final FloatBuffer data;
        public final ProjectionData projection;
        public final Encoding encoding;
        public final String source;

        public DepthFrame(long frameId, FloatBuffer data, ProjectionData projection,
                          Encoding encoding, String source) {
            this.frameId = frameId;
            this.data = data;
            this.projection = projection;
            this.encoding = encoding == null ? Encoding.STANDARD_NDC : encoding;
            this.source = source == null ? "unknown" : source;
        }
    }

    public static void submit(DepthFrame frame) {
        DEPTH_QUEUE.submit(frame);
    }

    public static DepthFrame peek(long expectedFrameId) {
        return DEPTH_QUEUE.peek(expectedFrameId);
    }

    public static DepthFrame poll(long expectedFrameId) {
        return DEPTH_QUEUE.poll(expectedFrameId);
    }

    public static void verifyComplete(long submitted) {
        if (pendingCaptureFrameId != -1L) throw new IllegalStateException("Depth capture still pending");
        DEPTH_QUEUE.verifyComplete(nextExportFrameId, submitted);
    }

    /** Clears all state for a new export. */
    public static void reset() {
        active = false;
        width = height = 0;
        fovDegrees = 70.0f;
        keyframeTargetFov = 70.0f;
        camX = camY = camZ = 0.0;
        camYaw = camPitch = 0.0f;
        nextExportFrameId = 0;
        pendingCaptureFrameId = -1L;
        submittedCaptureFrameId = -1L;
        IrisDepthCaptureState.reset();

        DEPTH_QUEUE.reset();
        pool = null;
    }
}
