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
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrCompression;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyexr.EXRChannelInfo;
import org.lwjgl.util.tinyexr.EXRAttribute;
import org.lwjgl.util.tinyexr.EXRHeader;
import org.lwjgl.util.tinyexr.EXRImage;
import org.lwjgl.util.tinyexr.TinyEXR;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Multi-layer OpenEXR writer using LWJGL tinyexr bindings.
 * Same approach as ReplayMod — SaveEXRImageToFile with EXRHeader/EXRImage.
 *
 * Perf: All native buffers and EXR structs are pre-allocated once and reused
 * across frames to eliminate per-frame allocation overhead (~40MB/frame).
 */
public class MultiLayerExrWriter implements FrameWriter<ExportFrame>, ParallelExrWriter.Encoder {

    private static final int NUM_CHANNELS = 5;
    private static final float INV_255 = 1.0f / 255.0f;

    // ReplayMod-proven order: A, B, G, R (matches BGRA pixel data layout)
    private static final String[] CHANNEL_NAMES = {
        "View Layer.Combined.A",
        "View Layer.Combined.B",
        "View Layer.Combined.G",
        "View Layer.Combined.R",
        "View Layer.Depth.Z"
    };

    private final Path outputDir;
    private final int width;
    private final int height;
    private final boolean linearizeDepth;
    private final ExrColorEncoding encoding;
    private final boolean transparent;
    private final int compressionType;
    private int frameCount;
    private boolean closed = false;

    // === Pre-allocated pixel buffers (reused every frame) ===
    private FloatBuffer rBuf, gBuf, bBuf, aBuf, zBuf;

    // === Pre-allocated EXR data structures ===
    private EXRHeader header;
    private EXRImage image;
    private EXRChannelInfo.Buffer channelInfo;
    private IntBuffer pixelTypes;
    private IntBuffer requestedTypes;
    private PointerBuffer imagePtrs;
    private final List<ByteBuffer> nameBufs = new ArrayList<>(NUM_CHANNELS);
    private EXRAttribute.Buffer customAttributes;
    private final List<ByteBuffer> customAttributeBuffers = new ArrayList<>(3);

    public MultiLayerExrWriter(Path outputDir, int width, int height, boolean linearizeDepth,
                               ExrColorEncoding encoding, boolean transparent, ExrCompression compression) throws IOException {
        this.outputDir = outputDir;
        this.width = width;
        this.height = height;
        this.linearizeDepth = linearizeDepth;
        this.encoding = encoding;
        // Associated alpha has no meaning once color is log encoded.
        this.transparent = transparent && !encoding.isLog();
        this.compressionType = switch (compression == null ? ExrCompression.ZIP : compression) {
            case NONE -> TinyEXR.TINYEXR_COMPRESSIONTYPE_NONE;
            case ZIPS -> TinyEXR.TINYEXR_COMPRESSIONTYPE_ZIPS;
            case ZIP -> TinyEXR.TINYEXR_COMPRESSIONTYPE_ZIP;
        };
        this.frameCount = 0;
        Files.createDirectories(outputDir);

        try {
            allocate(Math.multiplyExact(width, height));
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void allocate(int pixelCount) {
        // --- Pre-allocate pixel buffers (5 × width × height × 4 bytes) ---
        this.rBuf = MemoryUtil.memAllocFloat(pixelCount);
        this.gBuf = MemoryUtil.memAllocFloat(pixelCount);
        this.bBuf = MemoryUtil.memAllocFloat(pixelCount);
        this.aBuf = MemoryUtil.memAllocFloat(pixelCount);
        this.zBuf = MemoryUtil.memAllocFloat(pixelCount);

        // --- Pre-allocate EXR data structures ---
        this.header = EXRHeader.calloc();
        this.image = EXRImage.calloc();
        this.channelInfo = EXRChannelInfo.calloc(NUM_CHANNELS);
        this.pixelTypes = MemoryUtil.memAllocInt(NUM_CHANNELS);
        this.requestedTypes = MemoryUtil.memAllocInt(NUM_CHANNELS);
        this.imagePtrs = MemoryUtil.memAllocPointer(NUM_CHANNELS);

        // --- Pre-configure immutable channel metadata ---
        for (int i = 0; i < NUM_CHANNELS; i++) {
            ByteBuffer nameBuf = MemoryUtil.memUTF8(CHANNEL_NAMES[i]);
            nameBufs.add(nameBuf);
            channelInfo.get(i).name(nameBuf);
            pixelTypes.put(i, TinyEXR.TINYEXR_PIXELTYPE_FLOAT);
            // RGBA → HALF output; Depth → FLOAT output (ReplayMod pattern)
            requestedTypes.put(i, (i < 4) ? TinyEXR.TINYEXR_PIXELTYPE_HALF : TinyEXR.TINYEXR_PIXELTYPE_FLOAT);
        }

        // --- Pre-set image pointer table (native addresses are stable) ---
        // Channel order: A, B, G, R, Z
        imagePtrs.put(0, MemoryUtil.memAddress(aBuf));
        imagePtrs.put(1, MemoryUtil.memAddress(bBuf));
        imagePtrs.put(2, MemoryUtil.memAddress(gBuf));
        imagePtrs.put(3, MemoryUtil.memAddress(rBuf));
        imagePtrs.put(4, MemoryUtil.memAddress(zBuf));

        if (encoding != ExrColorEncoding.SDR) {
            customAttributes = EXRAttribute.calloc(1);
            ByteBuffer attributeName = MemoryUtil.memUTF8("chromaticities");
            customAttributeBuffers.add(attributeName);
            ByteBuffer attributeType = MemoryUtil.memUTF8("chromaticities");
            customAttributeBuffers.add(attributeType);
            ByteBuffer chromaticities = MemoryUtil.memAlloc(8 * Float.BYTES)
                    .order(ByteOrder.LITTLE_ENDIAN);
            customAttributeBuffers.add(chromaticities);
            // Red, green, blue and white, in OpenEXR chromaticities order.
            for (float value : switch (encoding) {
                case S_LOG3 -> new float[]{0.708f, 0.292f, 0.170f, 0.797f, 0.131f, 0.046f, 0.3127f, 0.3290f};
                case ACES_CCT -> new float[]{0.713f, 0.293f, 0.165f, 0.830f, 0.128f, 0.044f, 0.32168f, 0.33767f};
                default -> new float[]{0.6400f, 0.3300f, 0.3000f, 0.6000f, 0.1500f, 0.0600f, 0.3127f, 0.3290f};
            }) chromaticities.putFloat(value);
            chromaticities.flip();
            customAttributes.get(0)
                    .name(attributeName)
                    .type(attributeType)
                    .value(chromaticities);

        } else {
            customAttributes = null;
        }
    }

    /**
     * Writes one multi-layer EXR frame.
     * Fills pre-allocated buffers with new data, then calls tinyexr.
     */
    @Override public void write(ExportFrame frame) throws IOException {
        try (var pending = encode(frame)) {
            pending.publish();
        }
    }

    @Override public Pending encode(ExportFrame frame) throws IOException {
        if (closed) throw new IllegalStateException("EXR encoder closed");
        if (frame.width() != width || frame.height() != height || frame.id() < 0
                || frame.depth().frameId != frame.id())
            throw new IOException("Unexpected EXR dimensions or frame number " + frame.id());
        if (encoding == ExrColorEncoding.SDR) fillSdrColor(frame.color().pixels);
        else fillHdrColor(frame.color().linear);
        fillDepth(frame.depth());
        Pending pending = writeExr(frame.id());
        frameCount++;
        return pending;
    }

    private void fillSdrColor(int[] pixelArray) {
        float inv255 = INV_255;
        int pixelCount = width * height;
        if (pixelArray.length != pixelCount) throw new IllegalArgumentException("Wrong SDR frame size");
        for (int i = 0; i < pixelCount; i++) {
            int pixel = pixelArray[i];
            // 0xAABBGGRR → individual float channels
            int alpha = transparent ? pixel >>> 24 : 255;
            rBuf.put(i, ExrColor.linear(pixel & 255, alpha));
            gBuf.put(i, ExrColor.linear((pixel >>> 8) & 255, alpha));
            bBuf.put(i, ExrColor.linear((pixel >>> 16) & 255, alpha));
            aBuf.put(i, alpha * inv255);
        }
    }

    private void fillHdrColor(ByteBuffer rgba16f) {
        int pixelCount = width * height;
        int requiredBytes = pixelCount * 8;
        ByteBuffer data = rgba16f.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        data.rewind();
        if (data.remaining() < requiredBytes) {
            throw new IllegalArgumentException("RGBA16F frame is too small: "
                    + data.remaining() + " < " + requiredBytes);
        }
        if (encoding.isLog()) {
            LogColor log = LogColor.of(encoding);
            for (int i = 0; i < pixelCount; i++) {
                int offset = i * 8;
                float r = Float.float16ToFloat(data.getShort(offset));
                float g = Float.float16ToFloat(data.getShort(offset + 2));
                float b = Float.float16ToFloat(data.getShort(offset + 4));
                rBuf.put(i, log.encode(0, r, g, b));
                gBuf.put(i, log.encode(1, r, g, b));
                bBuf.put(i, log.encode(2, r, g, b));
                aBuf.put(i, 1f);
            }
            return;
        }
        for (int i = 0; i < pixelCount; i++) {
            int offset = i * 8;
            rBuf.put(i, Float.float16ToFloat(data.getShort(offset)));
            gBuf.put(i, Float.float16ToFloat(data.getShort(offset + 2)));
            bBuf.put(i, Float.float16ToFloat(data.getShort(offset + 4)));
            aBuf.put(i, transparent ? Math.clamp(Float.float16ToFloat(data.getShort(offset + 6)), 0f, 1f) : 1f);
        }
    }

    private void fillDepth(DepthCaptureState.DepthFrame depthFrame) {
        if (depthFrame == null || depthFrame.data == null) {
            throw new IllegalArgumentException("Missing depth frame");
        }
        FloatBuffer depthBuffer = depthFrame.data;

        if (depthBuffer.remaining() != width * height)
            throw new IllegalArgumentException("Wrong depth frame size");
        for (int y = 0; y < height; y++) {
            int source = (height - 1 - y) * width;
            for (int x = 0; x < width; x++) {
                zBuf.put(y * width + x, depthFrame.projection.convert(
                        depthBuffer.get(source + x), depthFrame.encoding, linearizeDepth));
            }
        }
    }

    /**
     * Writes the current buffer contents to an EXR file.
     * Reconfigures header/image each call (Init zeros fields; we re-apply).
     */
    private Pending writeExr(long frameNumber) throws IOException {
        // Reset header/image to zero (InitEXR does memset), then re-apply config
        TinyEXR.InitEXRHeader(header);
        TinyEXR.InitEXRImage(image);

        header.channels(channelInfo);
        header.num_channels(NUM_CHANNELS);
        header.pixel_types(pixelTypes);
        header.requested_pixel_types(requestedTypes);
        if (encoding != ExrColorEncoding.SDR) {
            header.num_custom_attributes(1);
            header.custom_attributes(customAttributes);
        }
        header.compression_type(compressionType);

        image.width(width);
        image.height(height);
        image.num_channels(NUM_CHANNELS);
        imagePtrs.rewind();
        image.images(imagePtrs);

        Path temporary = Files.createTempFile(outputDir, ".frame-" + frameNumber + "-", ".tmp");
        try (var stack = MemoryStack.stackPush()) {
            ByteBuffer pathBuf = stack.UTF8(temporary.toAbsolutePath().toString());
            PointerBuffer err = stack.callocPointer(1);
            long tinyExrStarted = System.nanoTime();
            int result = TinyEXR.SaveEXRImageToFile(image, header, pathBuf, err);
            long tinyExrNanos = System.nanoTime() - tinyExrStarted;
            if (result != 0) {
                long errAddr = err.get(0);
                try {
                    String error = errAddr != 0 ? MemoryUtil.memUTF8(errAddr) : "unknown error";
                    throw new IOException("TinyEXR failed for frame " + frameNumber + ": " + error + " (code " + result + ")");
                } finally {
                    if (errAddr != 0) TinyEXR.nFreeEXRErrorMessage(errAddr);
                }
            }
            if (ExportPerformanceTrace.sample(frameNumber))
                ExportPerformanceTrace.tinyExr(frameNumber, tinyExrNanos, Files.size(temporary),
                        compressionType, temporary.toString());
            return new Pending(frameNumber, temporary);
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(temporary); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    record Pending(long id, Path temporary) implements AutoCloseable {
        void publish() throws IOException {
            var filePath = temporary.resolveSibling(String.format(java.util.Locale.ROOT, "%04d.exr", id));
            try {
                Files.move(temporary, filePath, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, filePath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }

        @Override public void close() throws IOException { Files.deleteIfExists(temporary); }
    }

    public int getFrameCount() { return frameCount; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;

        // Free all pre-allocated native memory
        MemoryUtil.memFree(rBuf);
        MemoryUtil.memFree(gBuf);
        MemoryUtil.memFree(bBuf);
        MemoryUtil.memFree(aBuf);
        MemoryUtil.memFree(zBuf);
        MemoryUtil.memFree(imagePtrs);
        MemoryUtil.memFree(pixelTypes);
        MemoryUtil.memFree(requestedTypes);
        for (ByteBuffer b : nameBufs) MemoryUtil.memFree(b);
        for (ByteBuffer b : customAttributeBuffers) MemoryUtil.memFree(b);
        if (customAttributes != null) customAttributes.free();
        if (channelInfo != null) channelInfo.free();
        if (image != null) image.free();
        if (header != null) header.free();
    }
}
