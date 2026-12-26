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
package com.rethinkqaq.flashbackexportextras.integration;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.combo_options.VideoContainer;
import com.moulberry.flashback.configuration.FlashbackConfigV1;
//? if sdl {
/*import com.moulberry.flashback.utils.AsyncFileDialogs;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rethinkqaq.flashbackexportextras.mixins.SdlEventHandlerAccessor;
*///?} else {
import com.moulberry.flashback.exporting.AsyncFileDialogs;
import org.lwjgl.glfw.GLFW;
//?}
import com.moulberry.flashback.exporting.ExportSettings;
import com.moulberry.flashback.state.EditorStateManager;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExportMode;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;

/** Associate by identity, even for two identical jobs. Removed queue entries can be collected. */
public final class FlashbackExportBridge {
    private record Pending(WeakReference<ExportSettings> key, ExportRequest request) {}
    private static final ArrayList<Pending> pending = new ArrayList<>();
    private static final AtomicBoolean choosing = new AtomicBoolean();

    /** Flashback still reads the container after the EXR options replace its video controls. */
    public static void ensureExrContainer(FlashbackConfigV1.SubcategoryInternalExport config) {
        if (config.container == null) config.container = VideoContainer.PNG_SEQUENCE;
    }

    //? if >=26.1 {
    /*private static final java.util.ArrayDeque<com.moulberry.flashback.exporting.SaveableFramebufferQueue> deferredDownloads = new java.util.ArrayDeque<>();

    public static void deferDownloads(com.moulberry.flashback.exporting.SaveableFramebufferQueue queue) {
        deferredDownloads.addLast(queue);
    }

    public static void collectDeferredDownloads() {
        int count = deferredDownloads.size();
        for (int i = 0; i < count; i++) {
            var queue = deferredDownloads.removeFirst();
            try {
                com.moulberry.flashback.exporting.ImageFrame frame;
                while ((frame = queue.finishDownload()) != null) frame.close();
                if (queue.isEmpty()) queue.close();
                else deferredDownloads.addLast(queue);
            } catch (RuntimeException error) {
                deferredDownloads.addLast(queue);
                FlashbackExportExtras.LOGGER.error("Deferred color readback cleanup failed", error);
            }
        }
    }
    *///?}

    private static synchronized ExportSettings register(ExportSettings settings, ExportRequest.Options options) {
        pending.removeIf(entry -> entry.key.get() == null);
        Path output = settings.output();
        if (options.mode() == ExportMode.EXR) output = output.resolve(options.name());
        var request = new ExportRequest(output, settings.resolutionX(), settings.resolutionY(),
                settings.framerate(), settings.startTick(), settings.endTick(), options);
        pending.add(new Pending(new WeakReference<>(settings), request));
        return settings;
    }

    public static synchronized ExportSession take(ExportSettings settings) throws java.io.IOException {
        for (var it = pending.iterator(); it.hasNext();) {
            Pending item = it.next();
            ExportSettings key = item.key.get();
            if (key == null || key == settings) it.remove();
            if (key == settings) return new ExportSession(item.request.reserveExrDirectory());
        }
        return null;
    }

    public static CompletableFuture<ExportSettings> choose(String job, FlashbackConfigV1 config, int[] ticks,
                                                          Supplier<CompletableFuture<ExportSettings>> upstream) {
        return selectOnce(() -> {
            var prefs = FlashbackExportExtrasConfig.INSTANCE;
            if (prefs.getExportMode().isHdrVideo() && HdrExportState.isAvailable()) {
                // The export window shows the same message.
                String problem = hdrProblem(config, prefs.getExportMode());
                if (problem != null) {
                    FlashbackExportExtras.LOGGER.warn("HDR export was not started: {}", problem);
                    return CompletableFuture.completedFuture(null);
                }
            }
            String name = prefs.exrOutputName == null ? "" : prefs.exrOutputName.trim();
            if (name.isEmpty()) name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'_HH_mm"));
            name = name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (name.equals(".") || name.equals("..")) name = "export";
            var options = new ExportRequest.Options(prefs.getExportMode(), name, prefs.getExrCompression(),
                    prefs.depthLinearizeWorldSpace, prefs.getExrColorEncoding(),
                    prefs.exrTransparentBackground && EditorStateManager.getCurrent() != null
                            && !EditorStateManager.getCurrent().replayVisuals.renderSky, prefs.getHdrPeakBrightness(),
                    prefs.getHdrPaperWhite(), prefs.getVideoBitDepth(), prefs.resolveHdrRates(),
                    prefs.getHdrQualityPreset(), prefs.exportCameraPath, prefs.getCameraExportFormat(),
                    prefs.cameraPathRelativeOrigin, prefs.exrMaxThreads, prefs.getExrMemoryPercent())
                    .forRuntime(HdrExportState.isAvailable());
            var future = options.mode() == ExportMode.EXR ? exr(job, config, ticks, options) : upstream.get();
            return future.thenApply(settings -> settings == null ? null : register(settings, options));
        });
    }

    static <T> CompletableFuture<T> selectOnce(Supplier<CompletableFuture<T>> open) {
        if (!choosing.compareAndSet(false, true)) return CompletableFuture.completedFuture(null);
        try {
            var selection = open.get().whenComplete((result, failure) -> {
                choosing.set(false);
                if (failure != null) FlashbackExportExtras.LOGGER.error("Export selection failed", failure);
            });
            //? if sdl {
            /*return selection.exceptionally(failure -> null);
            *///?} else {
            return selection;
            //?}
        } catch (RuntimeException | Error failure) {
            choosing.set(false);
            //? if sdl {
            /*if (failure instanceof RuntimeException) {
                FlashbackExportExtras.LOGGER.error("Could not open export dialog", failure);
                return CompletableFuture.completedFuture(null);
            }
            *///?}
            throw failure;
        }
    }

    // Resolve a usable directory before opening the dialog, without changing saved preferences.
    public static String initialDirectory(String configured) {
        return initialDirectory(configured, Minecraft.getInstance().gameDirectory.toPath(), System.getProperty("user.home"));
    }

    static String initialDirectory(String configured, Path game, String home) {
        for (String candidate : new String[]{configured, game.toString(), home}) {
            if (candidate == null || candidate.isBlank()) continue;
            try {
                Path directory = Path.of(candidate).toAbsolutePath().normalize();
                if (Files.isDirectory(directory) && Files.isReadable(directory)) return directory.toString();
            } catch (InvalidPathException | SecurityException ignored) {
                // A stale path can come from another OS or an inaccessible drive.
            }
        }
        throw new IllegalStateException("No accessible initial directory for export");
    }

    private static CompletableFuture<ExportSettings> exr(String job, FlashbackConfigV1 config, int[] ticks,
                                                         ExportRequest.Options options) {
        var editor = EditorStateManager.getCurrent();
        var player = Minecraft.getInstance().player;
        var replay = Flashback.getReplayServer();
        if (editor == null || player == null || replay == null) return CompletableFuture.completedFuture(null);
        var state = editor.copy();
        var input = config.internalExport;
        int total = replay.getTotalReplayTicks();
        var range = editor.getFirstAndLastTicksInTracks();
        boolean explicit = ticks[0] >= 0 && ticks[1] >= 0;
        int first = Math.clamp(explicit ? ticks[0] : range.start(), 0, total);
        int last = Math.clamp(explicit ? ticks[1] : range.end() <= first ? total : range.end(), first, total);
        int width = input.resolution[0], height = input.resolution[1];
        double fps = Math.max(1, input.framerate[0]);
        boolean reset = input.resetRng, noGui = input.noGui;
        var position = player.position();
        float yaw = player.getYRot(), pitch = player.getXRot();
        //? if >=26.1 {
        /*var projection = input.projection;
        float zoom = input.orthographicZoom[0];
        if (panorama(config)) return CompletableFuture.completedFuture(null);
        *///?}
        // PNG_SEQUENCE only specifies directory semantics to ExportJob. No video codec is involved.
        String directory = initialDirectory(input.defaultExportPath);
        return AsyncFileDialogs.openFolderDialog(directory).thenApply(folder -> {
            if (folder == null || folder.isBlank()) return null;
            return new ExportSettings(job, state, position, yaw, pitch, width, height, first, last,
                    //? if >=26.1 {
                    /*projection, zoom, fps, reset, false,
                    *///?} else {
                    fps, reset,
                    //?}
                    VideoContainer.PNG_SEQUENCE, null, null, 0, options.transparent(), false, noGui,
                    //? if <26.1 {
                    false,
                    //?}
                    false, null, Path.of(folder), "%04d");
        });
    }

    /**
     * Vulkan only reports a finished color copy after two more submissions. Flashback submits once per frame, so
     * a loop that waits for the newest frame has to submit too. Otherwise it waits forever.
     */
    public static void submitGpu() {
        //? if >=26.2 {
        /*com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().submit();
        *///?}
    }

    /** Keep the cancel key and pending readbacks responsive under disk backpressure. */
    public static Runnable waitPump(ExportSession session) {
        return new Runnable() {
            private long pressed;
            @Override public void run() {
                //? if sdl {
                /*var client = (SdlEventHandlerAccessor) Minecraft.getInstance();
                RenderSystem.pollEvents(client.flashbackexportextras$events());
                boolean escape = InputConstants.isKeyDown(InputConstants.KEY_ESCAPE);
                *///?} else {
                //? if >=26.1 {
                /*com.mojang.blaze3d.systems.RenderSystem.pollEvents();
                long window = Minecraft.getInstance().getWindow().handle();
                *///?} else {
                GLFW.glfwPollEvents();
                long window = GLFW.glfwGetCurrentContext();
                //?}
                boolean escape = window != 0L && GLFW.glfwGetKey(window, GLFW.GLFW_KEY_ESCAPE) == GLFW.GLFW_PRESS;
                //?}
                GpuExportBackendFactory.endFrameOnRenderThread();
                if (!escape) {
                    pressed = 0;
                    return;
                }
                long now = System.nanoTime();
                if (pressed == 0) pressed = now;
                if (now - pressed >= 3_000_000_000L) session.cancel();
            }
        };
    }

    public static ProjectionData projection() {
        var matrix = com.moulberry.flashback.editor.ui.ReplayUI.lastProjectionMatrix;
        if (matrix == null) throw new IllegalStateException("Missing world projection");
        //? if >=26.2 {
        /*boolean zeroToOne = com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        *///?} else if >=26.1 {
        /*boolean zeroToOne = com.mojang.blaze3d.systems.RenderSystem.getDevice().isZZeroToOne();
        *///?} else {
        boolean zeroToOne = false;
        //?}
        return new ProjectionData(matrix.m22(), matrix.m23(), matrix.m32(), matrix.m33(), zeroToOne);
    }

    public static boolean unsupportedHdr(FlashbackConfigV1 config) {
        var input = config.internalExport;
        //? if >=26.1 {
        /*if (input.depthMap || panorama(config) || input.container.isImageSequence()) return true;
        *///?}
        return input.ssaa || input.container == VideoContainer.PNG_SEQUENCE;
    }

    /** The encoder Flashback will hand to the job. An unset or stale choice means the first one listed. */
    public static String videoEncoder(FlashbackConfigV1 config) {
        var input = config.internalExport;
        if (input.container == null) return null;
        var codecs = input.container.getSupportedVideoCodecs(input.transparentBackground);
        if (codecs == null || codecs.length == 0) return null;
        var codec = Arrays.asList(codecs).contains(input.videoCodec) ? input.videoCodec : codecs[0];
        String[] encoders = codec.getEncoders();
        if (encoders == null || encoders.length == 0) return null;
        return Arrays.asList(encoders).contains(input.selectedVideoEncoder) ? input.selectedVideoEncoder : encoders[0];
    }

    /** Why the current settings cannot produce HDR video, ready to display, or null when they can. */
    public static String hdrProblem(FlashbackConfigV1 config, ExportMode mode) {
        if (mode == ExportMode.S_LOG3 && !GpuExportBackendFactory.get().supportsSLog3())
            return I18n.get("flashbackexportextras.slog3_unavailable");
        if (unsupportedHdr(config)) return I18n.get("flashbackexportextras.hdr_options");
        int bits = FlashbackExportExtrasConfig.INSTANCE.getVideoBitDepth();
        if (bits < HdrEncoding.MIN_BITS) return I18n.get("flashbackexportextras.bit_depth_8");
        String selected = videoEncoder(config);
        String encoder = HdrEncoding.resolve(selected, bits);
        if (encoder == null)
            return I18n.get("flashbackexportextras.hdr_encoder_unsupported", String.valueOf(selected));
        var family = HdrEncoding.Family.of(encoder);
        if (bits > family.maxBits) return I18n.get("flashbackexportextras.hdr_encoder_depth", selected, bits);
        if (!HdrEncoding.fits(encoder, config.internalExport.container.extension()))
            return I18n.get("flashbackexportextras.hdr_container", encoder, config.internalExport.container.text());
        var ffmpeg = FfmpegProbe.poll();
        if (ffmpeg == null) return null;
        if (!ffmpeg.found()) return I18n.get("flashbackexportextras.hdr_ffmpeg_missing");
        if (!ffmpeg.has(encoder)) return I18n.get("flashbackexportextras.hdr_encoder_missing", encoder);
        return ffmpeg.writes(encoder, family.pixelFormat(bits)) ? null
                : I18n.get("flashbackexportextras.hdr_format_missing", encoder, bits);
    }

    public static boolean panorama(FlashbackConfigV1 config) {
        //? if >=26.1 {
        /*return switch (config.internalExport.projection) {
            case CUBE_MAP, EQUIRECTANGULAR -> true;
            default -> false;
        };
        *///?} else {
        return false;
        //?}
    }
}
