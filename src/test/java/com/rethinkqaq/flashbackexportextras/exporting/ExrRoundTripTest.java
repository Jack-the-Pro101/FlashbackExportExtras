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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrCompression;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyexr.*;
import java.nio.ByteOrder;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.util.tinyexr.TinyEXR.*;

class ExrRoundTripTest {
    @TempDir Path directory;

    @Test void readBackEveryCompressionAndAlphaMode() throws Exception {
        for (var compression : ExrCompression.values()) {
            for (boolean alpha : new boolean[]{true, false}) {
                var pool = new FrameBufferPool(3, 2, 8);
                try (var writer = new MultiLayerExrWriter(directory, 3, 2, true, false, alpha, compression)) {
                    for (int n = 0; n < 2; n++) {
                        var color = new ExportFrame.Color(new int[]{0, 0x80000080, 0xff0080ff, 0, 0, 0}, null);
                        try (var frame = frame(n, pool, color)) { writer.write(frame); }
                    }
                }
                float[][] channels = read("0001.exr", switch (compression) {
                    case NONE -> TINYEXR_COMPRESSIONTYPE_NONE;
                    case ZIP -> TINYEXR_COMPRESSIONTYPE_ZIP;
                    case ZIPS -> TINYEXR_COMPRESSIONTYPE_ZIPS;
                });
                assertEquals(alpha ? 0 : 1, channels[0][0]);
                assertEquals(alpha ? 128f / 255 : 1, channels[0][1], 0.001);
                assertEquals(1, channels[0][2]);
                assertEquals(alpha ? 128f / 255 : 0.21586, channels[3][1], 0.001);
                assertEquals(0.21586, channels[2][2], 0.001);
                assertEquals(1, channels[3][2]);
                assertArrayEquals(new float[]{2,3,4,5,6,7}, channels[4], 0.0001f);
            }
        }
    }

    @Test void parallelFramesMatchSequentialOutputForEveryChannel() throws Exception {
        for (var compression : ExrCompression.values()) {
            int code = switch (compression) {
                case NONE -> TINYEXR_COMPRESSIONTYPE_NONE;
                case ZIP -> TINYEXR_COMPRESSIONTYPE_ZIP;
                case ZIPS -> TINYEXR_COMPRESSIONTYPE_ZIPS;
            };
            for (boolean hdr : new boolean[]{false, true}) {
                var pool = new FrameBufferPool(3, 2, hdr ? 12 : 8);
                var factory = (ParallelExrWriter.Factory) () -> new MultiLayerExrWriter(
                        directory, 3, 2, true, hdr, true, compression);
                float[][][] expected = new float[12][][];
                for (int workers : new int[]{1, 2}) {
                    try (var output = new ParallelExrWriter(workers, 4, factory, () -> {}, () -> false, 5_000_000_000L)) {
                        for (int n = 0; n < expected.length; n++) {
                            long start = System.nanoTime();
                            while (n - output.written() >= 4) output.waitStep(start);
                            ExportFrame.Color color;
                            if (hdr) {
                                var bytes = MemoryUtil.memAlloc(48).order(ByteOrder.LITTLE_ENDIAN);
                                for (int i = 0; i < 24; i++) bytes.putShort(Float.floatToFloat16((n + i) / 8f));
                                color = new ExportFrame.Color(null, bytes.flip());
                            } else {
                                color = new ExportFrame.Color(new int[]{n | 0xff000000,0x80000080,0,1,2,3}, null);
                            }
                            var frame = frame(n, pool, color);
                            frame.depth().data.put(0, n / 16f);
                            output.submit(frame);
                        }
                        output.finish();
                        assertEquals(expected.length, output.written());
                        assertEquals(0, pool.borrowedCount());
                    }
                    for (int n = 0; n < expected.length; n++) {
                        var channels = read("%04d.exr".formatted(n), code);
                        if (workers == 1) expected[n] = channels;
                        else for (int i = 0; i < 5; i++) assertArrayEquals(expected[n][i], channels[i]);
                    }
                }
            }
        }
    }

    @Test void hdrIsNotDecodedTwice() throws Exception {
        var bytes = MemoryUtil.memAlloc(48).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 6; i++) {
            for (float sample : new float[]{2f, 0.5f, 0, 0.25f}) bytes.putShort(Float.floatToFloat16(sample));
        }
        var color = new ExportFrame.Color(null, bytes.flip());
        try (var frame = frame(0, new FrameBufferPool(3, 2, 12), color);
             var writer = new MultiLayerExrWriter(directory, 3, 2, true, true, true, ExrCompression.ZIP)) {
            writer.write(frame);
        }
        float[][] channels = read("0000.exr", TINYEXR_COMPRESSIONTYPE_ZIP);
        assertEquals(2, channels[3][0]);
        assertEquals(0.25, channels[0][0]);
    }

    private static ExportFrame frame(int n, FrameBufferPool pool, ExportFrame.Color color) {
        var data = pool.acquire().put(new float[]{0.5f,0.6f,0.7f,0.2f,0.3f,0.4f}).flip();
        var depth = new DepthCaptureState.DepthFrame(n, data, new ProjectionData(-0.1f,0,0,1,true),
                DepthCaptureState.Encoding.STANDARD_NDC, "test");
        return new ExportFrame(n, n / 60.0, 3, 2, color, depth, null, pool);
    }

    private float[][] read(String file, int compression) {
        String path = directory.resolve(file).toString();
        try (var stack = MemoryStack.stackPush()) {
            var version = EXRVersion.calloc(stack);
            var header = EXRHeader.calloc(stack);
            var image = EXRImage.calloc(stack);
            var error = stack.callocPointer(1);
            try {
                assertEquals(0, ParseEXRVersionFromFile(version, path));
                assertEquals(0, ParseEXRHeaderFromFile(header, version, path, error));
                assertEquals(compression, header.compression_type());
                assertEquals(5, header.num_channels());
                String[] names = {"Combined.A", "Combined.B", "Combined.G", "Combined.R", "Depth.Z"};
                for (int i = 0; i < names.length; i++) {
                    assertEquals("View Layer." + names[i], header.channels().get(i).nameString());
                    assertEquals(i == 4 ? TINYEXR_PIXELTYPE_FLOAT : TINYEXR_PIXELTYPE_HALF, header.pixel_types().get(i));
                    header.requested_pixel_types().put(i, TINYEXR_PIXELTYPE_FLOAT);
                }
                assertEquals(0, LoadEXRImageFromFile(image, header, path, error));
                assertEquals(3, image.width());
                assertEquals(2, image.height());
                float[][] data = new float[5][6];
                for (int i = 0; i < 5; i++) MemoryUtil.memFloatBuffer(image.images().get(i), 6).get(data[i]);
                return data;
            } finally {
                FreeEXRImage(image);
                FreeEXRHeader(header);
                if (error.get(0) != 0) nFreeEXRErrorMessage(error.get(0));
            }
        }
    }
}
