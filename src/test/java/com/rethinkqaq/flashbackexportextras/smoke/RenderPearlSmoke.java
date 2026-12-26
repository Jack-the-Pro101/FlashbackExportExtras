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
package com.rethinkqaq.flashbackexportextras.smoke;

//? if renderpearl {
/*
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
//? if pass_layout {
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
//?} else {
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//?}
import net.minecraft.resources.Identifier;
import java.util.Optional;
import java.util.OptionalDouble;
import com.moulberry.flashback.utils.AsyncFileDialogs;
import com.rethinkqaq.flashbackexportextras.integration.FlashbackExportBridge;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import org.joml.Vector4f;

// Test-only Fabric entrypoint. Never opens a world or a replay.
public final class RenderPearlSmoke implements ClientModInitializer {
    private boolean done;
    private int ticks;

    @Override public void onInitializeClient() {
        try {
            for (String target : new String[]{"editor.ui.windows.StartExportWindow", "exporting.ExportJob",
                    "exporting.SaveableFramebuffer", "exporting.ExportJob$TempFileInfo", "utils.AsyncFileDialogs",
                    "keyframe.impl.FOVKeyframe"}) {
                Class.forName("com.moulberry.flashback." + target, false, getClass().getClassLoader()).getDeclaredMethods();
            }
        } catch (ClassNotFoundException failure) {
            throw new AssertionError(failure);
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (done) return;
            if (++ticks > 1500) throw new AssertionError("Title screen timeout: " + client.gui.screen());
            if (client.gui.overlay() != null || !(client.gui.screen() instanceof TitleScreen)) return;
            done = true;
            verify();
            System.out.println("FEE_SMOKE title and GPU readback passed on " +
                    RenderSystem.getDevice().getDeviceInfo().backendName());
            client.stop();
        });
    }

    // RenderPearl's Vulkan upload helper only addresses the color aspect.
    // Generate real fragment depth on the same command stream as the readback.
    private static void drawGradient(CommandEncoder encoder, TextureTarget target) {
        var pipeline = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("fee_gpu_smoke", "gradient"))
                .withVertexShader(Identifier.fromNamespaceAndPath("flashbackexportextras", "core/flashbackexportextras_depth_copy"))
                .withFragmentShader(Identifier.fromNamespaceAndPath("fee_gpu_smoke", "core/gradient"))
                .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
                //? if pass_layout {
                .withColorTargetState(ColorTargetState.DEFAULT)
                //?} else {
                .withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA16_FLOAT, ColorTargetState.WRITE_ALL))
                //?}
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false).build();
        try (var pass = encoder.createRenderPass(() -> "FEE smoke gradient",
                //? if pass_layout {
                RenderPassLayout.simple("FEE smoke gradient", GpuFormat.RGBA16_FLOAT, GpuFormat.D32_FLOAT),
                //?}
                target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            //? if pass_layout {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            //?} else {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            //?}
            pass.draw(3, 1, 0, 0);
        }
    }

    private static void verify() {
        // Reproduce the first-export input through Flashback's actual SDL path filter,
        // without opening an interactive file picker or touching a replay.
        String initial = FlashbackExportBridge.initialDirectory(null);
        if (AsyncFileDialogs.filter(initial).isBlank() || !java.nio.file.Files.isDirectory(java.nio.file.Path.of(initial)))
            throw new AssertionError("No valid first-export directory");
        System.out.println("FEE_SMOKE first-export path filter passed");
        var target = new TextureTarget("FEE smoke", 8, 4, GpuFormat.RGBA16_FLOAT, GpuFormat.D32_FLOAT);
        var backend = GpuExportBackendFactory.get();
        float near = 0.05f, far = 1024f;
        var projection = new ProjectionData(near / (far - near), -1, near * far / (far - near), 0, true);
        boolean iris = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris");
        // A surface five blocks away was previously reconstructed as ~0.0505 with Iris.
        float fiveBlocks = (near / 5f - near / far) / (1 - near / far);
        // This probe deliberately retains every readback until the final flush.
        int samples = 7;
        var pool = new FrameBufferPool(8, 4, 8, samples);
        DepthCaptureState.begin(pool);
        try {
            // Wrap all staging slots. A copy recorded after the clear would return zero.
            for (int i = 0; i < samples; i++) {
                long id = DepthCaptureState.reserveExportFrameId();
                var encoder = RenderSystem.getDevice().createCommandEncoder();
                encoder.clearColorAndDepthTextures(target.getColorTexture(), new Vector4f(1, 1, 1, 0.5f),
                        target.getDepthTexture(), i == 1 ? fiveBlocks : (i + 1) / 8.0);
                // A spatial gradient also catches reversed rows and incorrect pixel strides.
                if (i == 0) drawGradient(encoder, target);
                if (iris && i == 1) IrisDepthCaptureState.markShaderPackPipelineActive();
                backend.captureDepthBeforeClear(encoder, target, 8, 4, projection, id);
                IrisDepthCaptureState.beginRenderFrame();
                DepthCaptureState.markCaptureSubmitted(id);
                encoder.clearDepthTexture(target.getDepthTexture(), 0.0);
                encoder.submit();
                backend.endFrame();
            }
            backend.flush();
            if (pool.borrowedCount() != samples) throw new AssertionError("Missing depth readback buffers");
            for (int i = 0; i < samples; i++) {
                var frame = DepthCaptureState.poll(i);
                if (frame == null || frame.encoding != DepthCaptureState.Encoding.REVERSED_NDC)
                    throw new AssertionError("Missing or mislabelled frame " + i);
                for (int p = 0; p < 32; p++) {
                    float depth = frame.data.get(p);
                    if (i == 1) {
                        float linear = frame.projection.convert(depth, frame.encoding, true);
                        float normalized = frame.projection.convert(depth, frame.encoding, false);
                        if (!(Math.abs(linear - 5f) < 0.001f && Math.abs(normalized - (1 - fiveBlocks)) < 0.00001f))
                            throw new AssertionError("Unexpected camera Z " + linear + ", normalized " + normalized);
                        continue;
                    }
                    float expected = i == 0 ? (p + 1) / 32f : (i + 1) / 8f;
                    if (depth != expected) throw new AssertionError(
                            "Depth " + depth + " != " + expected + " for frame " + i + " pixel " + p);
                }
                DepthCaptureState.releaseBuffer(frame.data);
            }
            DepthCaptureState.verifyComplete(samples);
            if (pool.borrowedCount() != 0) throw new AssertionError("Unreleased depth buffers");
            // The last frame of an export: Flashback submits once after starting its download.
            var downloads = new com.moulberry.flashback.exporting.SaveableFramebufferQueue(8, 4);
            downloads.startDownload(target, downloads.take(), false);
            RenderSystem.getDevice().createCommandEncoder().submit();
            com.rethinkqaq.flashbackexportextras.integration.ReadbackDrain.run(downloads::isEmpty, downloads::pendingCount,
                    () -> false, () -> {
                        FlashbackExportBridge.submitGpu();
                        RenderSystem.executePendingTasks();
                        try (var image = downloads.finishDownload()) { }
                    }, () -> {}, () -> java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L),
                    System::nanoTime, 5_000_000_000L);
            downloads.close();
            System.out.println("FEE_SMOKE final color readback passed");
            System.out.println("FEE_SMOKE five-block depth passed, simulated Iris pipeline=" + iris);
            //? if hdr {
            backend.captureSceneLinearHdr(target, 8, 4, 0);
            backend.captureHdr(target, 8, 4, 203, 1000, 0, com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackend.TRANSFER_PQ);
            backend.captureHdr(target, 8, 4, 203, 1000, 1, com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackend.TRANSFER_S_LOG3);
            backend.captureHdr(target, 8, 4, 4000, 1000, 2, com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackend.TRANSFER_PQ);
            backend.flush();
            var linear = SceneLinearHdrCaptureState.poll(0);
            try {
                if (linear == null || linear.data.getShort(0) != 0x3c00 || linear.data.getShort(6) != 0x3800)
                    throw new AssertionError("Unexpected scene-linear white or alpha");
            } finally {
                if (linear != null) SceneLinearHdrCaptureState.release(linear.data);
            }
            var pq = HdrVideoCaptureState.poll(0);
            try {
                if (pq == null || Math.abs(Short.toUnsignedInt(pq.data.getShort(0)) / 65535.0 - 0.580689) > 0.002)
                    throw new AssertionError("Unexpected PQ encoding of 203 nit paper white");
            } finally {
                if (pq != null) org.lwjgl.system.MemoryUtil.memFree(pq.data);
            }
            var slog3 = HdrVideoCaptureState.poll(1);
            try {
                if (slog3 == null || Math.abs(Short.toUnsignedInt(slog3.data.getShort(0)) / 65535.0 - 598 / 1023.0) > 0.001)
                    throw new AssertionError("Unexpected S-Log3 encoding of SDR white");
            } finally {
                if (slog3 != null) org.lwjgl.system.MemoryUtil.memFree(slog3.data);
            }
            var clipped = HdrVideoCaptureState.poll(2);
            try {
                if (clipped == null || Math.abs(Short.toUnsignedInt(clipped.data.getShort(0)) / 65535.0 - 0.751827) > 0.002)
                    throw new AssertionError("Highlights must clip at the 1000 nit peak");
            } finally {
                if (clipped != null) org.lwjgl.system.MemoryUtil.memFree(clipped.data);
            }
            System.out.println("FEE_SMOKE scene-linear, PQ and S-Log3 captures passed");
            //?}
        } finally {
            GpuExportBackendFactory.reset();
            GpuExportBackendFactory.releasePendingOnRenderThread();
            DepthCaptureState.reset();
            SceneLinearHdrCaptureState.reset();
            //? if hdr {
            HdrVideoCaptureState.reset();
            //?}
            target.destroyBuffers();
        }
    }
}
*///?}
