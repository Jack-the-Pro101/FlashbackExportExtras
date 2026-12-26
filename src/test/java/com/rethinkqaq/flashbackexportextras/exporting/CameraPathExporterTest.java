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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraPathExporterTest {

    @TempDir
    Path directory;

    @Test
    void jsonPreservesLargeWorldPositionPrecision() throws Exception {
        CameraPathExporter exporter = new CameraPathExporter(16.0f / 9.0f, 60.0, false);
        exporter.recordFrame(new Vec3(30_000_000.125, 80.25, -29_999_999.875), 15.0f, -5.0f, 42.5f);

        Path output = directory.resolve("camera.json");
        exporter.finish(output, CameraPathExporter.Format.JSON);

        JsonObject frame = JsonParser.parseString(Files.readString(output)).getAsJsonObject()
                .getAsJsonArray("frames").get(0).getAsJsonObject();
        assertEquals(-30_000_000.125,
                frame.getAsJsonArray("position").get(0).getAsDouble(), 0.000_001);
        assertEquals(42.5, frame.get("verticalFovDegrees").getAsDouble(), 0.000_001);
    }

    @Test
    void fusionImporterUsesVerticalAovAndCompositionTimeline() throws Exception {
        CameraPathExporter exporter = sampleExporter();
        Path output = directory.resolve("camera.lua");
        exporter.finish(output, CameraPathExporter.Format.FUSION_LUA);

        String script = Files.readString(output);
        assertTrue(script.contains("bmd.scriptapp(\"Fusion\")"));
        assertTrue(script.contains("camera.AovType = 0"));
        assertTrue(script.contains("camera:AddModifier(id, \"BezierSpline\")"));
        assertTrue(script.contains("camera:SetInput(\"AoV\", "));
        assertTrue(script.contains("camera:SetInput(\"Transform3DOp.Translate.X\", "));
        assertTrue(script.contains("camera:SetInput(\"Transform3DOp.Rotate.Y\", "));
        assertFalse(script.contains("camera.Transform3DOp."));
        assertTrue(script.contains("frameScale = compFps / exportFps"));
        assertFalse(script.contains("AngleofView"));
    }

    @Test
    void publishesCompletedFileWithoutLeavingTemporarySibling() throws Exception {
        CameraPathExporter exporter = sampleExporter();
        Path output = directory.resolve("camera.usda");
        exporter.finish(output, CameraPathExporter.Format.USDA);

        assertTrue(Files.isRegularFile(output));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void usdaDeclaresMinecraftBlocksAsMetres() throws Exception {
        CameraPathExporter exporter = sampleExporter();
        Path output = directory.resolve("camera.usda");
        exporter.finish(output, CameraPathExporter.Format.USDA);

        String usda = Files.readString(output);
        assertTrue(usda.contains("metersPerUnit = 1.0"));
    }

    @Test
    void usdaWritesFourScalarQuaternionComponents() throws Exception {
        Path output = directory.resolve("camera.usda");
        sampleExporter().finish(output, CameraPathExporter.Format.USDA);
        String text = Files.readString(output);
        String rotations = text.substring(text.indexOf("quatf xformOp:orient.timeSamples"),
                text.indexOf("float focalLength.timeSamples"));
        var samples = java.util.regex.Pattern.compile("(?m)^\\s*\\d+: \\(([^()]*)\\),?$").matcher(rotations);
        int count = 0;
        while (samples.find()) {
            String[] components = samples.group(1).split(",");
            assertEquals(4, components.length);
            for (String component : components) assertTrue(Float.isFinite(Float.parseFloat(component.trim())));
            count++;
        }
        assertEquals(2, count);
    }

    @Test
    void fusionLongSequenceReusesOneTimeVariable() throws Exception {
        CameraPathExporter exporter = new CameraPathExporter(16.0f / 9.0f, 60.0, false);
        for (int i = 0; i < 360; i++) exporter.recordFrame(new Vec3(i, 70, 20), 0, 0, 70);
        Path output = directory.resolve("long.lua");
        exporter.finish(output, CameraPathExporter.Format.FUSION_LUA);
        String script = Files.readString(output);
        assertEquals(1, script.lines().filter(line -> line.equals("local t")).count());
        assertEquals(360, script.lines().filter(line -> line.startsWith("t = startFrame + ")).count());
        assertFalse(script.contains("local t = startFrame"));
        assertTrue(script.contains("t = startFrame + 359 * frameScale"));
    }

    @Test
    void siblingNamingAndCollisions() throws Exception {
        for (var format : CameraPathExporter.Format.values()) {
            Path expected = directory.resolve("my.home." + format.extension());
            assertEquals(expected, CameraPathExporter.sibling(directory.resolve("my.home.mp4"), false, format));
            assertEquals(expected, CameraPathExporter.sibling(directory.resolve("my.home"), true, format));
            Files.writeString(expected, "existing");
            var camera = sampleExporter();
            assertEquals(directory.resolve("my.home_2." + format.extension()), camera.finish(expected, format));
            assertEquals(directory.resolve("my.home_3." + format.extension()), camera.finish(expected, format));
            assertEquals("existing", Files.readString(expected));
        }
    }

    @Test
    void concurrentExportsCannotReplaceEachOther() throws Exception {
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var paths = new java.util.HashSet<Path>();
            var results = new java.util.ArrayList<java.util.concurrent.Future<Path>>();
            for (int i = 0; i < 8; i++) results.add(executor.submit(() ->
                    sampleExporter().finish(directory.resolve("home.json"), CameraPathExporter.Format.JSON)));
            for (var future : results) paths.add(future.get());
            assertEquals(8, paths.size());
            assertTrue(paths.contains(directory.resolve("home_8.json")));
        }
    }

    @Test
    void afterEffectsImporterUsesLanguageIndependentPropertyNames() throws Exception {
        Path output = directory.resolve("camera.jsx");
        sampleExporter().finish(output, CameraPathExporter.Format.AFTER_EFFECTS_JSX);
        String script = Files.readString(output);
        assertTrue(script.contains("camera.property(\"ADBE Transform Group\")"));
        assertTrue(script.contains("transform.property(\"ADBE Position\")"));
        assertTrue(script.contains("transform.property(\"ADBE Orientation\")"));
        assertTrue(script.contains("transform.property(\"ADBE Rotate X\")"));
        assertTrue(script.contains("camera.property(\"ADBE Camera Options Group\").property(\"ADBE Camera Zoom\")"));
        assertTrue(script.contains("position.setValueAtTime("));
        assertTrue(script.contains("orientation.setValueAtTime("));
        assertTrue(script.contains("zoom.setValueAtTime("));
    }

    @Test
    void afterEffectsLayerCoversEveryExportedFrame() throws Exception {
        for (double fps : new double[]{30, 60, 30000.0 / 1001.0}) {
            CameraPathExporter exporter = new CameraPathExporter(16.0f / 9.0f, fps, false);
            for (int i = 0; i < 302; i++) exporter.recordFrame(new Vec3(i, 0, 0), 0, 0, 70);
            Path output = directory.resolve("camera-" + fps + ".jsx");
            exporter.finish(output, CameraPathExporter.Format.AFTER_EFFECTS_JSX);
            String script = Files.readString(output);
            var outPoint = java.util.regex.Pattern.compile("camera\\.outPoint = ([0-9.]+);").matcher(script);
            assertTrue(outPoint.find());
            assertEquals(302 / fps, Double.parseDouble(outPoint.group(1)), 1e-9);
            assertTrue(script.contains("camera.startTime = 0;"));
            assertTrue(script.contains("camera.inPoint = 0;"));
            var keys = java.util.regex.Pattern.compile("position\\.setValueAtTime\\(([0-9.]+),").matcher(script);
            double last = -1;
            int count = 0;
            while (keys.find()) { last = Double.parseDouble(keys.group(1)); count++; }
            assertEquals(302, count);
            assertEquals(301 / fps, last, 1e-9);
        }
    }

    @Test
    void afterEffectsCameraFacesAlongConvertedMinecraftForward() throws Exception {
        CameraPathExporter exporter = new CameraPathExporter(16.0f / 9.0f, 30, false);
        float[][] angles = {{0, 0}, {90, 0}, {-90, 0}, {180, 0}, {0, 30}, {0, -30}, {45, 30}, {-120, -40}};
        for (float[] angle : angles) exporter.recordFrame(new Vec3(1, 2, 3), angle[0], angle[1], 70);
        Path output = directory.resolve("directions.jsx");
        exporter.finish(output, CameraPathExporter.Format.AFTER_EFFECTS_JSX);
        String script = Files.readString(output);
        assertTrue(script.contains("comp.width / 2 + -1.000000000 * WORLD_SCALE, comp.height / 2 - 2.000000000 * WORLD_SCALE, 3.000000000 * WORLD_SCALE"));
        var keys = java.util.regex.Pattern.compile("orientation\\.setValueAtTime\\([^,]+, \\[0, ([^,]+), 0\\]\\);\\s*rotationX\\.setValueAtTime\\([^,]+, ([^)]+)\\);")
                .matcher(script);
        int i = 0;
        while (keys.find()) {
            double y = Math.toRadians(Double.parseDouble(keys.group(1)));
            double x = Math.toRadians(Double.parseDouble(keys.group(2)));
            double yaw = Math.toRadians(angles[i][0]), pitch = Math.toRadians(angles[i][1]);
            assertEquals(Math.sin(yaw) * Math.cos(pitch), Math.sin(y) * Math.cos(x), 1e-7);
            assertEquals(Math.sin(pitch), -Math.sin(x), 1e-7);
            assertEquals(Math.cos(yaw) * Math.cos(pitch), Math.cos(y) * Math.cos(x), 1e-7);
            i++;
        }
        assertEquals(angles.length, i);
    }

    private static CameraPathExporter sampleExporter() {
        CameraPathExporter exporter = new CameraPathExporter(16.0f / 9.0f, 60.0, true);
        exporter.recordFrame(new Vec3(10.0, 70.0, 20.0), 0.0f, 0.0f, 70.0f);
        exporter.recordFrame(new Vec3(11.0, 70.5, 21.0), 10.0f, -2.0f, 70.0f);
        return exporter;
    }
}
