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
package com.rethinkqaq.flashbackexportextras.gpu;

//? if renderpearl {
/*
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
//? if pass_layout {
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
//?} else {
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//?}
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.rethinkqaq.flashbackexportextras.exporting.DepthCaptureState;
import com.rethinkqaq.flashbackexportextras.exporting.HdrExportState;
//? if hdr {
import com.rethinkqaq.flashbackexportextras.exporting.HdrVideoCaptureState;
//?}
import com.rethinkqaq.flashbackexportextras.exporting.IrisDepthCaptureState;
import com.rethinkqaq.flashbackexportextras.exporting.ProjectionData;
import com.rethinkqaq.flashbackexportextras.exporting.SceneLinearHdrCaptureState;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.EnumMap;
import java.util.Optional;

// Render-thread only. Each stream has its own target and three fenced staging buffers.
final class RenderPearlExportBackend implements GpuExportBackend {
    private static final long TIMEOUT_NS = 1_000_000_000L;
    private final EnumMap<Stream, Ring> rings = new EnumMap<>(Stream.class);

    private record HdrParameters(float paperWhite, float peak, int transfer) {}

    private enum Stream {
        DEPTH("depth_copy", GpuFormat.R32_FLOAT, 4),
        LINEAR("scene_linear_hdr_blaze", GpuFormat.RGBA16_FLOAT, 8),
        HDR("hdr_color_transform_blaze", GpuFormat.RGBA16_UNORM, 8);

        final String sampler;
        final GpuFormat format;
        final int stride;
        final RenderPipeline pipeline;
        //? if pass_layout {
        final RenderPassLayout layout;
        //?}

        Stream(String shader, GpuFormat format, int stride) {
            this.format = format;
            //? if pass_layout {
            layout = RenderPassLayout.simple("FEE " + shader, format);
            //?}
            this.stride = stride;
            boolean depth = format == GpuFormat.R32_FLOAT;
            sampler = depth ? "InDepth" : "InSampler";
            var bindings = BindGroupLayout.builder().withUniform(sampler, UniformType.COMBINED_IMAGE_SAMPLER);
            if (format == GpuFormat.RGBA16_UNORM) bindings.withUniform("HdrParameters", UniformType.UNIFORM_BUFFER);
            pipeline = RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("flashbackexportextras", "pipeline/" + shader))
                    .withVertexShader(shaderId(depth ? shader : "hdr_color_transform_blaze"))
                    .withFragmentShader(shaderId(shader))
                    .withBindGroupLayout(bindings.build())
                    //? if pass_layout {
                    .withColorTargetState(ColorTargetState.DEFAULT)
                    //?} else {
                    .withColorTargetState(new ColorTargetState(Optional.empty(), format, ColorTargetState.WRITE_ALL))
                    //?}
                    .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                    .withCull(false).build();
        }

        private static Identifier shaderId(String shader) {
            return Identifier.fromNamespaceAndPath("flashbackexportextras", "core/flashbackexportextras_" + shader);
        }
    }

    @Override public boolean supportsHdr() { return HdrExportState.isHdrModLoaded(); }
    @Override public boolean supportsSceneLinearHdr() { return supportsHdr(); }

    @Override
    public void captureDepth(RenderTarget target, int width, int height, ProjectionData projection, long frameId) {
        captureDepthBeforeClear(null, target, width, height, projection, frameId);
    }

    @Override
    public void captureDepthBeforeClear(Object clearEncoder, RenderTarget target, int width, int height,
                                        ProjectionData projection, long frameId) {
        capture(Stream.DEPTH, (CommandEncoder) clearEncoder, target, width, height, frameId, projection, null);
    }

    @Override
    public void captureSceneLinearHdr(RenderTarget target, int width, int height, long frameId) {
        capture(Stream.LINEAR, null, target, width, height, frameId, null, null);
    }

    @Override
    public void captureHdr(RenderTarget target, int width, int height, float paperWhite, float peakBrightness,
                           long frameId, int transferFunction) {
        capture(Stream.HDR, null, target, width, height, frameId, null,
                new HdrParameters(paperWhite, peakBrightness, transferFunction));
    }

    private void capture(Stream stream, CommandEncoder borrowed, RenderTarget target, int width, int height,
                         long frameId, ProjectionData projection, HdrParameters hdr) {
        RenderSystem.assertOnRenderThread();
        GpuTextureView input = stream == Stream.DEPTH ? target.getDepthTextureView() : target.getColorTextureView();
        if (input == null) throw new IllegalStateException("Missing " + stream + " attachment for frame " + frameId);
        Ring ring = rings.computeIfAbsent(stream, key -> new Ring(key, width, height));
        if (width != ring.width || height != ring.height) throw new IllegalStateException("Export resolution changed");
        // The depth pass must precede the clear in the same command stream.
        CommandEncoder encoder = borrowed != null ? borrowed : RenderSystem.getDevice().createCommandEncoder();
        if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris")) {
            IrisCompat.record(ring, encoder, input, frameId, projection, hdr);
        } else {
            ring.record(encoder, input, frameId, projection, hdr);
        }
        if (borrowed == null) encoder.submit();
    }

    // Iris 1.12 can redirect both pass creation and pipeline lookup while rendering the world.
    // Keep the optional class reference out of the vanilla path and restore nested bypasses.
    private static final class IrisCompat {
        private static boolean warnedDepthFallback;

        static boolean reversedDepth(ProjectionData projection) {
            try {
                return net.irisshaders.iris.api.v0.IrisApi.getInstance().isReverseZDuringShaders();
            } catch (LinkageError | RuntimeException failure) {
                if (!warnedDepthFallback) {
                    warnedDepthFallback = true;
                    com.rethinkqaq.flashbackexportextras.FlashbackExportExtras.LOGGER.warn(
                            "Cannot query Iris depth direction, using the world projection", failure);
                }
                return projection.reversed();
            }
        }

        static void record(Ring ring, CommandEncoder encoder, GpuTextureView input,
                           long id, ProjectionData projection, HdrParameters hdr) {
            boolean previous = net.irisshaders.iris.vertices.ImmediateState.bypass;
            net.irisshaders.iris.vertices.ImmediateState.bypass = true;
            try {
                ring.record(encoder, input, id, projection, hdr);
            } finally {
                net.irisshaders.iris.vertices.ImmediateState.bypass = previous;
            }
        }
    }

    @Override public void endFrame() {
        for (Ring ring : rings.values()) ring.collect(0, true);
    }

    @Override public void flush() {
        for (Ring ring : rings.values()) ring.collect(TIMEOUT_NS, true);
    }

    @Override public boolean releaseOnRenderThread() {
        for (Ring ring : rings.values()) if (!ring.collect(0, false)) return false;
        close();
        return true;
    }

    @Override public void close() {
        for (Ring ring : rings.values()) ring.collect(TIMEOUT_NS, false);
        for (Ring ring : rings.values()) ring.destroy();
        rings.clear();
    }

    private static final class Slot {
        GpuBuffer buffer;
        GpuFence fence;
        long id;
        ProjectionData projection;
        boolean iris;
        DepthCaptureState.Encoding encoding;
    }

    private static final class Ring {
        private final Stream stream;
        private final int width, height, bytes;
        private final Slot[] slots = {new Slot(), new Slot(), new Slot()};
        private int next;
        private GpuTexture texture;
        private GpuTextureView view;
        private GpuBuffer parameters;

        Ring(Stream stream, int width, int height) {
            this.stream = stream;
            this.width = width;
            this.height = height;
            bytes = Math.multiplyExact(Math.multiplyExact(width, height), stream.stride);
            var device = RenderSystem.getDevice();
            try {
                texture = device.createTexture(() -> "FEE " + stream,
                        GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC,
                        stream.format, width, height, 1, 1);
                view = device.createTextureView(texture);
                for (Slot slot : slots) {
                    slot.buffer = device.createBuffer(() -> "FEE readback " + stream,
                            GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, bytes);
                }
                if (stream == Stream.HDR) {
                    parameters = device.createBuffer(() -> "FEE HDR parameters",
                            GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 16);
                }
            } catch (RuntimeException | Error failure) {
                destroy();
                throw failure;
            }
        }

        void record(CommandEncoder encoder, GpuTextureView source, long id, ProjectionData projection,
                    HdrParameters hdr) {
            Slot slot = slots[next];
            collect(slot, TIMEOUT_NS, true);
            if (stream == Stream.DEPTH) {
                // Iris depth direction is pass-specific. The fence may signal in a later frame.
                slot.iris = IrisDepthCaptureState.isShaderPackPipelineActive();
                boolean reversed = slot.iris ? IrisCompat.reversedDepth(projection) : projection.reversed();
                slot.encoding = reversed ? DepthCaptureState.Encoding.REVERSED_NDC : DepthCaptureState.Encoding.STANDARD_NDC;
            }
            if (parameters != null) {
                try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
                    encoder.writeToBuffer(parameters.slice(), stack.calloc(16)
                            .putFloat(0, hdr.paperWhite()).putFloat(4, hdr.peak()).putInt(8, hdr.transfer()));
                }
            }
            //? if pass_layout {
            try (RenderPass pass = encoder.createRenderPass(() -> "FEE " + stream, stream.layout, view, Optional.empty())) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(stream.pipeline, pass.activeSubpass()));
            //?} else {
            try (RenderPass pass = encoder.createRenderPass(() -> "FEE " + stream, view, Optional.empty())) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(stream.pipeline));
            //?}
                pass.setUniform(stream.sampler, source, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                if (parameters != null) pass.setUniform("HdrParameters", parameters);
                pass.draw(3, 1, 0, 0);
            }
            //? if pass_layout {
            encoder.copyTextureToBuffer(texture, slot.buffer, 0L, 0);
            //?} else {
            encoder.copyTextureToBuffer(texture, slot.buffer, 0L, () -> {}, 0);
            //?}
            slot.id = id;
            slot.projection = projection;
            slot.fence = encoder.createFence();
            next = (next + 1) % slots.length;
        }

        boolean collect(long timeout, boolean deliver) {
            boolean complete = true;
            for (Slot slot : slots) complete &= collect(slot, timeout, deliver);
            return complete;
        }

        private boolean collect(Slot slot, long timeout, boolean deliver) {
            if (slot.fence == null) return true;
            if (!slot.fence.awaitCompletion(timeout)) {
                if (timeout == 0) return false;
                throw new IllegalStateException("Timed out reading " + stream + " frame " + slot.id);
            }
            slot.fence.close();
            slot.fence = null;
            if (!deliver) return true;
            try (var mapped = slot.buffer.slice().map(true, false)) {
                ByteBuffer data = mapped.data().slice(0, bytes).order(ByteOrder.LITTLE_ENDIAN);
                if (stream == Stream.DEPTH) {
                    var copy = DepthCaptureState.acquireBuffer();
                    try {
                        copy.put(data.asFloatBuffer()).flip();
                    } catch (RuntimeException | Error failure) {
                        DepthCaptureState.releaseBuffer(copy);
                        throw failure;
                    }
                    DepthCaptureState.submit(new DepthCaptureState.DepthFrame(slot.id, copy, slot.projection,
                            slot.encoding, slot.iris ? "Iris main depth" : "RenderPearl main depth"));
                } else {
                    var copy = MemoryUtil.memAlloc(bytes).put(data).flip();
                    //? if hdr {
                    if (stream == Stream.HDR) HdrVideoCaptureState.submit(slot.id, copy);
                    else
                    //?}
                    SceneLinearHdrCaptureState.submit(slot.id, copy);
                }
            }
            return true;
        }

        void destroy() {
            for (Slot slot : slots) if (slot.buffer != null) slot.buffer.close();
            if (parameters != null) parameters.close();
            if (view != null) view.close();
            if (texture != null) texture.close();
        }
    }
}
*///?}
