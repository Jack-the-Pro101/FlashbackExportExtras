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
package com.rethinkqaq.flashbackexportextras.mixins;

import com.mojang.blaze3d.pipeline.RenderTarget;

import com.moulberry.flashback.exporting.*;
//? if hdr {
import com.rethinkqaq.flashbackexportextras.integration.HdrVideoWriter;
//?}
import com.rethinkqaq.flashbackexportextras.integration.FlashbackExportBridge;
import com.rethinkqaq.flashbackexportextras.integration.DownloadTag;
import com.rethinkqaq.flashbackexportextras.integration.ExrVideoWriter;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExportMode;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;
import com.rethinkqaq.flashbackexportextras.exporting.*;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackend;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;
import com.rethinkqaq.flashbackexportextras.integration.HdrModSettings;
import com.rethinkqaq.flashbackexportextras.integration.ExportFailureWindow;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
/*? if >=26.1 {*/
/*import org.spongepowered.asm.mixin.injection.Coerce;
*//*?}*/
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;

import java.nio.file.Path;

@Mixin(value = ExportJob.class, remap = false)
public class MixinExportJob {

    @Unique private ExportSession feeSession;
    @Unique private ExrVideoWriter feeExr;
    @Shadow private void submitDownloadedFrames(VideoWriter writer, SaveableFramebufferQueue downloader,
                                               boolean drain) { throw new AssertionError(); }
    @Shadow private int writtenFrames;

    //? if >=1.21.5 {
    /*@Inject(method = "finishFrameNormal", at = @At("RETURN"), remap = false)
    *///?} else {
    @Inject(method = "finishFrame", at = @At("RETURN"), remap = false)
    //?}
    private void flashbackexportextras$observeCancel(CallbackInfoReturnable<Boolean> result) {
        if (feeSession != null && Boolean.TRUE.equals(result.getReturnValue())) feeSession.cancel();
        if (feeFramePending) {
            flashbackexportextras$recordCameraFrame();
            feeFramePending = false;
        }
    }

    @Shadow
    private ExportSettings settings;

    @Unique private boolean feeFramePending;

    @Unique
    private CameraPathExporter cameraExporter;

    @Unique
    private boolean isExrMode;

    @Unique
    private boolean isExrSceneLinearHdr;

    /** HDR10 or S-Log3 video. */
    @Unique
    private boolean isHdrMode;

    @Unique
    private boolean isSLog3Mode;

    @Unique
    private boolean flashbackexportextras_sessionActive;

    /**
     * The next EXR color download must consume the depth frame reserved for
     * the same Flashback output frame.  This counter is local to the export
     * session and deliberately independent from the asynchronous queue size.
     */
    @Unique
    private long flashbackexportextras_nextDepthColorFrameId;

    /*? if hdr {*/
    @Unique
    private HdrVideoWriter hdrWriterRef;

    /*?}*/

    /*? if >=26.1 {*/
    /*@WrapOperation(method = "run",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/ExportJob;createVideoWriter(Lcom/moulberry/flashback/exporting/ExportSettings;Lcom/moulberry/flashback/exporting/ExportJob$TempFileInfo;)Lcom/moulberry/flashback/exporting/VideoWriter;"),
            remap = false)
    private VideoWriter flashbackexportextras$createOrDelegateWriter(ExportSettings settings, @Coerce Object tempFileInfo, Operation<VideoWriter> original) throws IOException {
        String tempFileName = tempFileInfo == null ? null
                : ((ExportJobTempFileInfoAccess) tempFileInfo).flashbackexportextras$getName();
        VideoWriter writer = flashbackexportextras$createWriter(settings, tempFileName);
        return writer != null ? writer : original.call(settings, tempFileInfo);
    }
    *//*?} else {*/
    @WrapOperation(method = "run",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/ExportJob;createVideoWriter(Lcom/moulberry/flashback/exporting/ExportSettings;Ljava/lang/String;)Lcom/moulberry/flashback/exporting/VideoWriter;"),
            remap = false)
    private VideoWriter flashbackexportextras$createOrDelegateWriter(ExportSettings settings, String tempFileName, Operation<VideoWriter> original) throws IOException {
        VideoWriter writer = flashbackexportextras$createWriter(settings, tempFileName);
        return writer != null ? writer : original.call(settings, tempFileName);
    }
    /*?}*/

    @Unique
    private VideoWriter flashbackexportextras$createWriter(ExportSettings settings, String tempFileName) throws IOException {
        FlashbackExportExtras.LOGGER.info(
                "ExportJob creating writer: output={}, container={}, resolution={}x{}, temp={}",
                settings.output(), settings.container(), settings.resolutionX(), settings.resolutionY(), tempFileName);
        if (feeSession == null) return null;
        if (isExrMode && feeSession.request.options().sceneLinear() && !isExrSceneLinearHdr) {
            FlashbackExportExtras.LOGGER.warn(
                    "HDR EXR color is unavailable in this runtime; exporting standard SDR color");
        }
        if (isExrMode) {
            Path outputDir = feeSession.request.output();
            FlashbackExportExtras.LOGGER.info("OpenEXR frame output directory: {}", outputDir);
            feeExr = new ExrVideoWriter(feeSession,
                    isExrSceneLinearHdr ? feeSession.request.options().color() : ExrColorEncoding.SDR);
            return feeExr;
        }
        /*? if hdr {*/
        if (isHdrMode) {
            //? if >=26.1 {
            /*if (settings.depthMap() || settings.projection() == com.moulberry.flashback.combo_options.ExportProjection.CUBE_MAP
                    || settings.projection() == com.moulberry.flashback.combo_options.ExportProjection.EQUIRECTANGULAR)
                throw new IOException("HDR video requires a single color view");
            *///?}
            if (settings.ssaa()) throw new IOException("HDR video does not support SSAA");
            if (tempFileName == null || java.nio.file.Files.isDirectory(settings.output()))
                throw new IOException("HDR video requires a video file");
            Path tempPath = Path.of(tempFileName);
            if (isSLog3Mode && !GpuExportBackendFactory.get().supportsSLog3())
                throw new IOException("S-Log3 video is unavailable on this Minecraft version");
            var options = feeSession.request.options();
            var ffmpeg = FfmpegProbe.poll();
            var family = HdrEncoding.Family.of(HdrEncoding.resolve(settings.encoder(), options.bits()));
            if (family == null) throw new IOException("Encoder " + settings.encoder() + " cannot write HDR video");
            var encoding = new HdrEncoding(settings.encoder(), options.bits(), isSLog3Mode, options.preset(),
                    options.rates().get(family), !isSLog3Mode && ffmpeg != null && ffmpeg.mastering() ? options.peakNits() : 0,
                    settings.recordAudio() ? settings.stereoAudio() ? 2 : 1 : 0,
                    settings.audioCodec() == null ? null : settings.audioCodec().name());
            FlashbackExportExtras.LOGGER.info("HDR export temporary path: {}, final path: {}, {}",
                    tempPath, settings.output(), encoding);
            hdrWriterRef = new HdrVideoWriter(feeSession, tempPath, encoding);
            return hdrWriterRef;
        }
        /*?}*/
        return null;
    }

    @Unique
    private void flashbackexportextras$configureExportModes() {
        /*? if hdr {*/
        isHdrMode = feeSession.request.options().mode().isHdrVideo()
                && HdrExportState.isAvailable() && GpuExportBackendFactory.get().supportsHdr();
        isSLog3Mode = isHdrMode && feeSession.request.options().mode() == ExportMode.S_LOG3;
        /*?} else {*/
        /*isHdrMode = false;
        *//*?}*/
        isExrMode = feeSession.request.options().mode() == ExportMode.EXR;
        isExrSceneLinearHdr = isExrMode && feeSession.request.options().sceneLinear()
                && HdrExportState.isAvailable()
                && GpuExportBackendFactory.get().supportsSceneLinearHdr();
    }

    // === doExport HEAD ===

    @Inject(method = "doExport", at = @At("HEAD"), remap = false)
    private void onDoExportStart(VideoWriter videoWriter, SaveableFramebufferQueue downloader,
                                  CallbackInfo ci) {
        FlashbackExportExtras.LOGGER.info("ExportJob doExport started: writer={}",
                videoWriter == null ? "null" : videoWriter.getClass().getName());
        if (feeSession == null) return;
        feeSession.start();
        flashbackexportextras_sessionActive = true;
        flashbackexportextras_nextDepthColorFrameId = 0L;
        DepthCaptureState.reset();
        SceneLinearHdrCaptureState.reset();
        /*? if hdr {*/
        HdrVideoCaptureState.reset();
        /*?}*/

        ExportJob self = (ExportJob) (Object) this;

        if (isExrMode) {
            DepthCaptureState.width = self.getWidth();
            DepthCaptureState.height = self.getHeight();
            DepthCaptureState.begin(feeExr.pool());
        }

        /*? if hdr {*/
        if (isHdrMode) {
            int w = self.getWidth();
            int h = self.getHeight();
            HdrExportState.width = w;
            HdrExportState.height = h;
            HdrExportState.activate();
            FlashbackExportExtras.LOGGER.info("{} export: {}x{} paper white={} nits, peak={} nits", isSLog3Mode ? "S-Log3" : "HDR10",
                    w, h, feeSession.request.options().paperWhiteNits(), feeSession.request.options().peakNits());
        }
        /*?}*/

        if (feeSession.request.options().camera()) {
            float aspectRatio = (float) settings.resolutionX() / (float) settings.resolutionY();
            cameraExporter = new CameraPathExporter(aspectRatio, settings.framerate(),
                    feeSession.request.options().relative());
        }
    }

    // === Reserve a depth frame before Flashback renders it ===

    @WrapOperation(method = "doExport",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/SaveableFramebufferQueue;take()Lcom/moulberry/flashback/exporting/SaveableFramebuffer;"),
            remap = false)
    private SaveableFramebuffer flashbackexportextras$reserveDepthFrame(
            SaveableFramebufferQueue downloader, Operation<SaveableFramebuffer> original) {
        if (isExrMode) feeExr.beforeCapture(() -> {
            FlashbackExportBridge.submitGpu();
            submitDownloadedFrames(feeExr, downloader,
                    //? if >=26.1 {
                    /*false
                    *///?} else {
                    true
                    //?}
            );
        });
        SaveableFramebuffer framebuffer = original.call(downloader);
        feeFramePending = cameraExporter != null;
        if (isExrMode) {
            long frameId = DepthCaptureState.reserveExportFrameId();
            FlashbackExportExtras.LOGGER.debug("Reserved depth capture frame {}", frameId);
        }
        return framebuffer;
    }

    // === Start color download after the matching depth capture ===

    @WrapOperation(method = "doExport",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/SaveableFramebufferQueue;startDownload(Lcom/mojang/blaze3d/pipeline/RenderTarget;Lcom/moulberry/flashback/exporting/SaveableFramebuffer;Z)V"),
            remap = false)
    private void flashbackexportextras$captureAndStartDownload(
            SaveableFramebufferQueue downloader, RenderTarget target, SaveableFramebuffer framebuffer,
            boolean flag, Operation<Void> original) {
        if (isExrMode) {
            long frameId = DepthCaptureState.submittedCaptureFrameId();
            if (frameId != flashbackexportextras_nextDepthColorFrameId
                    || !DepthCaptureState.wasCaptureSubmitted(frameId)) {
                throw new IllegalStateException("No matching depth capture completed before color download: "
                        + "expected=" + flashbackexportextras_nextDepthColorFrameId + ", actual=" + frameId);
            }
            feeExr.capture(frameId, (DownloadTag) (Object) framebuffer, new ExportFrame.Camera(
                    DepthCaptureState.camX, DepthCaptureState.camY, DepthCaptureState.camZ,
                    DepthCaptureState.camYaw, DepthCaptureState.camPitch, DepthCaptureState.keyframeTargetFov));
            if (isExrSceneLinearHdr) {
                GpuExportBackendFactory.get().captureSceneLinearHdr(
                        target, target.width, target.height, frameId);
            }
        }
        flashbackexportextras$captureHdrBeforeDownload(target);
        original.call(downloader, target, framebuffer, flag);
        if (isExrMode) {
            flashbackexportextras_nextDepthColorFrameId++;
        }
    }

    @Unique
    private void flashbackexportextras$captureHdrBeforeDownload(RenderTarget target) {
        /*? if hdr {*/
        if (!isHdrMode) return;
        if (target == null) return;

        var options = feeSession.request.options();
        long frameId = hdrWriterRef.reserve();
        GpuExportBackendFactory.get().captureHdr(
                target, target.width, target.height, options.paperWhiteNits(), options.peakNits(), frameId,
                isSLog3Mode ? GpuExportBackend.TRANSFER_S_LOG3 : GpuExportBackend.TRANSFER_PQ);
        hdrWriterRef.drain();
        /*?}*/
    }

    //? if >=1.21.5 {
    /*@Inject(method = "doExport",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/VideoWriter;finish(Ljava/util/function/Consumer;)V"),
            remap = false)
    private void flashbackexportextras$flushGpuBeforeFinish(VideoWriter videoWriter,
                                                     SaveableFramebufferQueue downloader,
                                                     CallbackInfo ci) {
        flashbackexportextrasFlushGpuReadback();
    }
    *///?} else {
    @Inject(method = "doExport",
            at = @At(value = "INVOKE",
                    target = "Lcom/moulberry/flashback/exporting/VideoWriter;finish()V"),
            remap = false)
    private void flashbackexportextras$flushGpuBeforeFinish(VideoWriter videoWriter,
                                                     SaveableFramebufferQueue downloader,
                                                     CallbackInfo ci) {
        flashbackexportextrasFlushGpuReadback();
    }
    //?}

    @Unique
    private void flashbackexportextrasFlushGpuReadback() {
        if (feeSession != null) feeSession.drain();
        if ((!isExrMode && !isHdrMode) || feeSession.cancelled()) return;
        FlashbackExportExtras.LOGGER.info("Export GPU flush started: exr={}, hdr={}", isExrMode, isHdrMode);
        GpuExportBackendFactory.get().flush();
        FlashbackExportExtras.LOGGER.info("Export GPU flush completed");
    }

    // Sample once per output, including upstream depth-only exports.

    @Unique
    private void flashbackexportextras$recordCameraFrame() {
        if (cameraExporter == null) return;
        Vec3 pos = new Vec3(DepthCaptureState.camX, DepthCaptureState.camY, DepthCaptureState.camZ);
        cameraExporter.recordFrame(pos, DepthCaptureState.camYaw, DepthCaptureState.camPitch,
                DepthCaptureState.keyframeTargetFov);
    }

    // === Export session finalization ===

    //? if >=26.1 {
    /*@WrapOperation(method = "run", at = @At(value = "INVOKE",
            target = "Lcom/moulberry/flashback/exporting/SaveableFramebufferQueue;close()V"), remap = false)
    private void flashbackexportextras$closeDownloads(SaveableFramebufferQueue queue, Operation<Void> original) {
        if (isExrMode && !queue.isEmpty()) FlashbackExportBridge.deferDownloads(queue);
        else original.call(queue);
    }

    @WrapOperation(method = "doExport", at = @At(value = "INVOKE",
            target = "Lcom/moulberry/flashback/exporting/ExportJob;submitDownloadedFrames(Lcom/moulberry/flashback/exporting/VideoWriter;Lcom/moulberry/flashback/exporting/SaveableFramebufferQueue;Z)V"), remap = false)
    private void flashbackexportextras$drainDownloads(ExportJob job, VideoWriter writer,
            SaveableFramebufferQueue queue, boolean finalDrain, Operation<Void> original) {
        if (!isExrMode || !finalDrain) {
            original.call(job, writer, queue, finalDrain);
            return;
        }
        com.rethinkqaq.flashbackexportextras.integration.ReadbackDrain.run(queue::isEmpty, queue::pendingCount,
                feeSession::cancelled, () -> {
                    FlashbackExportBridge.submitGpu();
                    original.call(job, writer, queue, false);
                },
                FlashbackExportBridge.waitPump(feeSession),
                () -> java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L),
                System::nanoTime, java.util.concurrent.TimeUnit.SECONDS.toNanos(120));
    }
    *///?}

    @WrapMethod(method = "run", remap = false)
    private void flashbackexportextras$reportFailure(Operation<Void> original) {
        try {
            flashbackexportextras$runExportSession(original);
        } catch (RuntimeException failure) {
            // Flashback's own exporter keeps its behaviour, unless only our camera path failed.
            boolean ours = failure instanceof ExportFailedException
                    || feeSession != null && feeSession.request.options().mode() != ExportMode.VIDEO;
            if (!ours || !ExportFailedException.isRecoverable(failure)) throw failure;
            FlashbackExportExtras.LOGGER.error("Export failed", failure);
            // The next queued job would likely hit the same problem. It stays in the queue.
            ExportJobQueue.drainingQueue = false;
            ExportFailureWindow.show(ExportFailedException.explain(failure));
        }
    }

    @Unique
    private void flashbackexportextras$runExportSession(Operation<Void> original) {
        boolean completed = false;
        // The mode must be known before Flashback allocates its download buffers.
        try {
            feeSession = FlashbackExportBridge.take(settings);
        } catch (IOException failure) {
            throw new ExportFailedException("Could not create the EXR output directory", failure);
        }
        if (feeSession != null) flashbackexportextras$configureExportModes();
        boolean hdr10 = isHdrMode && !isSLog3Mode;
        try (var ignored = HdrModSettings.duringExport(isExrMode || isHdrMode,
                hdr10 ? feeSession.request.options().paperWhiteNits() : 0,
                hdr10 ? feeSession.request.options().peakNits() : 0)) {
            original.call();
            completed = feeSession != null && feeSession.state() == ExportSession.State.DRAINING;
            if (completed && isExrMode && (!feeExr.finished() || feeExr.published() != writtenFrames)) {
                completed = false;
                throw new IllegalStateException("Incomplete EXR export: published=" + feeExr.published()
                        + ", expected=" + writtenFrames);
            }
        } catch (java.util.concurrent.CancellationException cancelled) {
            if (feeSession == null || !feeSession.cancelled()) throw cancelled;
            ExportJobQueue.drainingQueue = false;
        } finally {
            try {
                if (feeExr != null) feeExr.close();
            } finally {
                flashbackexportextras$finishExportSession(completed);
            }
        }
    }

    // Flashback catches a failed move and reports the temporary location instead.
    @WrapOperation(method = "run", at = @At(value = "INVOKE",
            target = "Ljava/nio/file/Files;move(Ljava/nio/file/Path;Ljava/nio/file/Path;[Ljava/nio/file/CopyOption;)Ljava/nio/file/Path;"),
            remap = false)
    private Path flashbackexportextras$publish(Path from, Path to, java.nio.file.CopyOption[] options,
                                               Operation<Path> original) {
        if (isHdrMode && feeSession.cancelled()) return to;
        boolean published = false;
        try {
            Path result = original.call(from, to, options);
            published = true;
            return result;
        } finally {
            if (!published && feeSession != null) feeSession.fail();
        }
    }

    @Unique
    private void flashbackexportextras$finishExportSession(boolean completed) {
        if (!flashbackexportextras_sessionActive) return;
        FlashbackExportExtras.LOGGER.info("Export session cleanup started: completed={}", completed);
        if (!completed) feeSession.fail();
        if (feeSession.cancelled() || (isExrMode && !completed)) ExportJobQueue.drainingQueue = false;
        RuntimeException cameraExportFailure = null;
        if (completed && cameraExporter != null && writtenFrames > 0) {
            try {
                if (cameraExporter.getFrameCount() != writtenFrames)
                    throw new IOException("Camera samples " + cameraExporter.getFrameCount() + " != " + writtenFrames);
                Path output = feeSession.request.output();
                var cameraFormat = feeSession.request.options().format();
                Path cameraPath = cameraExporter.finish(CameraPathExporter.sibling(
                        output, isExrMode || java.nio.file.Files.isDirectory(output), cameraFormat), cameraFormat);
                FlashbackExportExtras.LOGGER.info("Camera path ({}) : {} frames → {}", cameraFormat,
                        cameraExporter.getFrameCount(), cameraPath);
            } catch (Exception e) {
                FlashbackExportExtras.LOGGER.error("Failed to finalize camera path", e);
                cameraExportFailure = new ExportFailedException("Failed to export selected camera path", e);
            }
        }

        flashbackexportextras$cleanupStep("HDR export state", () -> {
            /*? if hdr {*/
            HdrExportState.deactivate();
            /*?}*/
        });
        flashbackexportextras$cleanupStep("depth frame state", DepthCaptureState::reset);
        flashbackexportextras$cleanupStep("scene-linear HDR frame state", SceneLinearHdrCaptureState::reset);
        flashbackexportextras$cleanupStep("HDR10 frame state", () -> {
            /*? if hdr {*/
            HdrVideoCaptureState.reset();
            /*?}*/
        });
        flashbackexportextras$cleanupStep("GPU backend", GpuExportBackendFactory::reset);
        feeExr = null;
        cameraExporter = null;
        isExrMode = false;
        isExrSceneLinearHdr = false;
        isHdrMode = false;
        isSLog3Mode = false;
        flashbackexportextras_nextDepthColorFrameId = 0L;
        /*? if hdr {*/
        hdrWriterRef = null;
        /*?}*/
        flashbackexportextras_sessionActive = false;
        FlashbackExportExtras.LOGGER.info("Export session cleanup completed");
        if (cameraExportFailure != null) {
            feeSession.fail();
            throw cameraExportFailure;
        }
        if (completed) feeSession.complete();
    }

    @Unique
    private void flashbackexportextras$cleanupStep(String name, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (Throwable e) {
            FlashbackExportExtras.LOGGER.error("Export cleanup step failed: {}", name, e);
        }
    }
}
