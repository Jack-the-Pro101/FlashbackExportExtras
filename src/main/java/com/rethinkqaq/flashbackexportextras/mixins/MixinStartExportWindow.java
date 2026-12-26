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

import com.moulberry.flashback.configuration.FlashbackConfigV1;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.rethinkqaq.flashbackexportextras.integration.ExportFailureWindow;
import com.rethinkqaq.flashbackexportextras.integration.ExportWindowLayout;
import com.rethinkqaq.flashbackexportextras.integration.ExrMemoryUi;
import com.rethinkqaq.flashbackexportextras.integration.FlashbackExportBridge;
import com.rethinkqaq.flashbackexportextras.integration.RateControlUi;
import com.moulberry.flashback.state.EditorState;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExportMode;
import com.rethinkqaq.flashbackexportextras.exporting.CameraPathExporter;
import com.rethinkqaq.flashbackexportextras.exporting.HdrExportState;
import com.rethinkqaq.flashbackexportextras.exporting.HdrEncoding;
import com.rethinkqaq.flashbackexportextras.gpu.GpuExportBackendFactory;
import imgui.moulberry90.ImGui;
import imgui.moulberry90.flag.ImGuiCol;
import imgui.moulberry90.type.ImString;
import net.minecraft.client.resources.language.I18n;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


import java.util.concurrent.CompletableFuture;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import com.moulberry.flashback.exporting.ExportSettings;

/**
 * GUI additions:
 * - Format selector: Video / OpenEXR Sequence (Depth)
 * - Camera path export checkbox + relative origin sub-option
 */
@Mixin(value = com.moulberry.flashback.editor.ui.windows.StartExportWindow.class, remap = false)
public class MixinStartExportWindow {

    @Shadow @Final private static int[] startEndTick;

    @WrapMethod(method = "createExportSettings", remap = false)
    private static CompletableFuture<ExportSettings> flashbackexportextras$choose(String name, FlashbackConfigV1 config,
            Operation<CompletableFuture<ExportSettings>> original) {
        return FlashbackExportBridge.choose(name, config, startEndTick, () -> original.call(name, config));
    }

    private static final ImString EXR_OUTPUT_NAME = new ImString("", 128);
    private static boolean exrOutputNameInitialized;
    private static final DateTimeFormatter EXR_DEFAULT_NAME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'_HH_mm");

    /** Refresh the automatic EXR directory name whenever Flashback opens this window. */
    @Inject(method = "open", at = @At("HEAD"), remap = false)
    private static void flashbackexportextras$resetOutputNameOnOpen(CallbackInfo ci) {
        exrOutputNameInitialized = false;
        var prefs = FlashbackExportExtrasConfig.INSTANCE;
        if (prefs.applyStereoDefault) {
            com.moulberry.flashback.Flashback.getConfig().internalExport.stereoAudio = true;
            prefs.applyStereoDefault = false;
            FlashbackExportExtrasConfig.save();
        }
    }

    /** Draw only the controls relevant to the selected output. */
    @Inject(method = "renderVideoOptions", at = @At("HEAD"), remap = false, cancellable = true)
    private static void addFormatSelector(EditorState editorState, FlashbackConfigV1 config,
                                           CallbackInfo ci) {
        // Format radio buttons
        ImGui.text(I18n.get("flashbackexportextras.export_format") + ":");
        ImGui.sameLine();

        boolean isExr = FlashbackExportExtrasConfig.INSTANCE.getExportMode() == ExportMode.EXR;
        if (ImGui.radioButton(I18n.get("flashbackexportextras.format_video"), !isExr)) {
            FlashbackExportExtrasConfig.INSTANCE.setExportMode(ExportMode.VIDEO);
            FlashbackExportExtrasConfig.save();
        }
        ImGui.sameLine();
        if (ImGui.radioButton(I18n.get("flashbackexportextras.format_exr"), isExr)) {
            FlashbackExportExtrasConfig.INSTANCE.setExportMode(ExportMode.EXR);
            FlashbackExportExtrasConfig.save();
        }

        if (FlashbackExportExtrasConfig.INSTANCE.getExportMode() == ExportMode.EXR) {
            FlashbackExportBridge.ensureExrContainer(config.internalExport);
            if (FlashbackExportBridge.panorama(config)) {
                ImGui.textWrapped(I18n.get("flashbackexportextras.exr_panorama"));
            }
            ImGui.spacing();
            ImGui.textWrapped(I18n.get("flashbackexportextras.exr_info"));

            if (!exrOutputNameInitialized) {
                String configuredName = FlashbackExportExtrasConfig.INSTANCE.exrOutputName == null
                        ? "" : FlashbackExportExtrasConfig.INSTANCE.exrOutputName.trim();
                if (configuredName.isEmpty()
                        || FlashbackExportExtrasConfig.INSTANCE.exrOutputNameAutoGenerated) {
                    configuredName = LocalDateTime.now().format(EXR_DEFAULT_NAME_FORMAT);
                    FlashbackExportExtrasConfig.INSTANCE.exrOutputName = configuredName;
                    FlashbackExportExtrasConfig.INSTANCE.exrOutputNameAutoGenerated = true;
                    FlashbackExportExtrasConfig.save();
                }
                EXR_OUTPUT_NAME.set(configuredName);
                exrOutputNameInitialized = true;
            }
            if (ImGui.inputText(I18n.get("flashbackexportextras.exr_output_name"), EXR_OUTPUT_NAME)) {
                FlashbackExportExtrasConfig.INSTANCE.exrOutputName = EXR_OUTPUT_NAME.get().trim();
                FlashbackExportExtrasConfig.INSTANCE.exrOutputNameAutoGenerated = false;
                FlashbackExportExtrasConfig.save();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(I18n.get("flashbackexportextras.exr_output_name_tooltip"));
            }

            boolean sky = editorState == null || editorState.replayVisuals.renderSky;
            var prefs = FlashbackExportExtrasConfig.INSTANCE;
            boolean log = prefs.getExrColorEncoding().isLog() && HdrExportState.isAvailable()
                    && GpuExportBackendFactory.get().supportsSceneLinearHdr();
            if (sky || log) ImGui.beginDisabled();
            if (ImGui.checkbox(I18n.get("flashbackexportextras.transparent"),
                    !sky && !log && prefs.exrTransparentBackground)) {
                prefs.exrTransparentBackground = !prefs.exrTransparentBackground;
                FlashbackExportExtrasConfig.save();
            }
            if (sky || log) ImGui.endDisabled();
            if (log) ImGui.textWrapped(I18n.get("flashbackexportextras.exr_log_alpha"));
            else if (sky || prefs.exrTransparentBackground)
                ImGui.textWrapped(I18n.get(sky ? "flashbackexportextras.disable_sky" : "flashbackexportextras.alpha_note"));

            // Color channels are always 16-bit float. The saved video depth is left alone.
            ImGui.beginDisabled();
            if (ImGui.beginCombo(I18n.get("flashbackexportextras.bit_depth"),
                    I18n.get("flashbackexportextras.bit_depth_exr"))) ImGui.endCombo();
            ImGui.endDisabled();

            // Depth linearization option
            boolean lin = FlashbackExportExtrasConfig.INSTANCE.depthLinearizeWorldSpace;
            if (ImGui.checkbox(I18n.get("flashbackexportextras.linearize_depth"), lin)) {
                FlashbackExportExtrasConfig.INSTANCE.depthLinearizeWorldSpace = !lin;
                FlashbackExportExtrasConfig.save();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(I18n.get("flashbackexportextras.linearize_depth_tooltip"));
            }

            FlashbackExportExtrasConfig.ExrCompression compression =
                    FlashbackExportExtrasConfig.INSTANCE.getExrCompression();
            String compressionLabel = switch (compression) {
                case ZIP -> I18n.get("flashbackexportextras.exr_compression_zip");
                case ZIPS -> I18n.get("flashbackexportextras.exr_compression_zips");
                case NONE -> I18n.get("flashbackexportextras.exr_compression_none");
            };
            if (ImGui.beginCombo(I18n.get("flashbackexportextras.exr_compression"), compressionLabel)) {
                if (ImGui.selectable(I18n.get("flashbackexportextras.exr_compression_zip"),
                        compression == FlashbackExportExtrasConfig.ExrCompression.ZIP)) {
                    FlashbackExportExtrasConfig.INSTANCE.exrCompression = FlashbackExportExtrasConfig.ExrCompression.ZIP;
                    FlashbackExportExtrasConfig.save();
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(I18n.get("flashbackexportextras.exr_compression_zip_tooltip"));
                }
                if (ImGui.selectable(I18n.get("flashbackexportextras.exr_compression_zips"),
                        compression == FlashbackExportExtrasConfig.ExrCompression.ZIPS)) {
                    FlashbackExportExtrasConfig.INSTANCE.exrCompression = FlashbackExportExtrasConfig.ExrCompression.ZIPS;
                    FlashbackExportExtrasConfig.save();
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(I18n.get("flashbackexportextras.exr_compression_zips_tooltip"));
                }
                if (ImGui.selectable(I18n.get("flashbackexportextras.exr_compression_none"),
                        compression == FlashbackExportExtrasConfig.ExrCompression.NONE)) {
                    FlashbackExportExtrasConfig.INSTANCE.exrCompression = FlashbackExportExtrasConfig.ExrCompression.NONE;
                    FlashbackExportExtrasConfig.save();
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(I18n.get("flashbackexportextras.exr_compression_none_tooltip"));
                }
                ImGui.endCombo();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(I18n.get("flashbackexportextras.exr_compression_tooltip"));
            }

            /*? if hdr {*/
            boolean sceneLinearHdrAvailable = HdrExportState.isAvailable()
                    && GpuExportBackendFactory.get().supportsSceneLinearHdr();
            if (sceneLinearHdrAvailable) {
                FlashbackExportExtrasConfig.ExrColorEncoding encoding =
                        FlashbackExportExtrasConfig.INSTANCE.getExrColorEncoding();
                String encodingLabel = switch (encoding) {
                    case SDR -> I18n.get("flashbackexportextras.exr_color_sdr");
                    case SCENE_LINEAR -> I18n.get("flashbackexportextras.exr_color_scene_linear");
                    case S_LOG3 -> I18n.get("flashbackexportextras.exr_color_slog3");
                    case ACES_CCT -> I18n.get("flashbackexportextras.exr_color_acescct");
                };
                if (ImGui.beginCombo(I18n.get("flashbackexportextras.exr_color"), encodingLabel)) {
                    for (FlashbackExportExtrasConfig.ExrColorEncoding candidate
                            : FlashbackExportExtrasConfig.ExrColorEncoding.values()) {
                        String candidateLabel = switch (candidate) {
                            case SDR -> I18n.get("flashbackexportextras.exr_color_sdr");
                            case SCENE_LINEAR -> I18n.get("flashbackexportextras.exr_color_scene_linear");
                            case S_LOG3 -> I18n.get("flashbackexportextras.exr_color_slog3");
                            case ACES_CCT -> I18n.get("flashbackexportextras.exr_color_acescct");
                        };
                        if (ImGui.selectable(candidateLabel, candidate == encoding)) {
                            FlashbackExportExtrasConfig.INSTANCE.exrColorEncoding = candidate;
                            FlashbackExportExtrasConfig.save();
                        }
                    }
                    ImGui.endCombo();
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(I18n.get("flashbackexportextras.exr_color_tooltip"));
                }
            } else if (FlashbackExportExtrasConfig.INSTANCE.getExrColorEncoding()
                    != FlashbackExportExtrasConfig.ExrColorEncoding.SDR) {
                ImGui.textWrapped(I18n.get("flashbackexportextras.exr_scene_linear_hdr_unavailable"));
            }
            /*?}*/

            ExrMemoryUi.render(prefs, config.internalExport);

            // Skip normal renderVideoOptions (container dropdown, codecs, bitrate)
            ci.cancel();
            return;
        }

        /*? if hdr {*/
        // === HDR Export options (only shown when HDR Mod is available) ===
        if (HdrExportState.isAvailable() && GpuExportBackendFactory.get().supportsHdr()) {
            ImGui.spacing();
            int bits = flashbackexportextras$bitDepthCombo();
            boolean tooShallow = bits < HdrEncoding.MIN_BITS;
            if (tooShallow) ImGui.beginDisabled();
            flashbackexportextras$hdrModeCheckbox(ExportMode.HDR10, "flashbackexportextras.hdr_export");
            flashbackexportextras$hdrModeCheckbox(ExportMode.S_LOG3, "flashbackexportextras.slog3_export");
            if (tooShallow) ImGui.endDisabled();
            else if (!FlashbackExportExtrasConfig.INSTANCE.getExportMode().isHdrVideo()) {
                ImGui.textWrapped(I18n.get("flashbackexportextras.bit_depth_unused"));
            }
            if (FlashbackExportExtrasConfig.INSTANCE.getExportMode().isHdrVideo()) {
                flashbackexportextras$hdrVideoOptions(config);
            }
        }
        /*?}*/
    }

    /** Returns the selected depth. HDR modes need 10 bits, so choosing 8 returns to standard video. */
    @Unique
    private static int flashbackexportextras$bitDepthCombo() {
        var prefs = FlashbackExportExtrasConfig.INSTANCE;
        int bits = prefs.getVideoBitDepth();
        if (ImGui.beginCombo(I18n.get("flashbackexportextras.bit_depth"),
                I18n.get("flashbackexportextras.bit_depth_value", bits))) {
            for (int candidate : FlashbackExportExtrasConfig.BIT_DEPTHS) {
                if (ImGui.selectable(I18n.get("flashbackexportextras.bit_depth_value", candidate), candidate == bits)) {
                    prefs.videoBitDepth = candidate;
                    if (candidate < HdrEncoding.MIN_BITS && prefs.getExportMode().isHdrVideo()) {
                        prefs.setExportMode(ExportMode.VIDEO);
                    }
                    FlashbackExportExtrasConfig.save();
                }
            }
            ImGui.endCombo();
        }
        if (ImGui.isItemHovered()) ImGui.setTooltip(I18n.get("flashbackexportextras.bit_depth_tooltip"));
        bits = prefs.getVideoBitDepth();
        ImGui.textWrapped(I18n.get(HdrEncoding.isLossless(bits)
                ? "flashbackexportextras.bit_depth_lossless" : "flashbackexportextras.bit_depth_" + bits));
        return bits;
    }

    @Unique
    private static void flashbackexportextras$hdrModeCheckbox(ExportMode mode, String key) {
        boolean selected = FlashbackExportExtrasConfig.INSTANCE.getExportMode() == mode;
        if (ImGui.checkbox(I18n.get(key), selected)) {
            FlashbackExportExtrasConfig.INSTANCE.setExportMode(selected ? ExportMode.VIDEO : mode);
            FlashbackExportExtrasConfig.save();
        }
        if (ImGui.isItemHovered()) ImGui.setTooltip(I18n.get(key + "_tooltip"));
    }

    /** Offer only the controls the selected encoder honours. Flashback draws its own pickers below. */
    @Unique
    private static void flashbackexportextras$hdrVideoOptions(FlashbackConfigV1 config) {
        var prefs = FlashbackExportExtrasConfig.INSTANCE;
        String problem = FlashbackExportBridge.hdrProblem(config, prefs.getExportMode());
        if (problem != null) {
            ImGui.pushStyleColor(ImGuiCol.Text, 1.0f, 0.6f, 0.35f, 1.0f);
            ImGui.textWrapped(problem);
            ImGui.popStyleColor();
        }

        if (prefs.getExportMode() == ExportMode.HDR10) {
            int[] white = {prefs.getHdrPaperWhite()};
            if (ImGui.sliderInt(I18n.get("flashbackexportextras.hdr_paper_white"), white, 80, 480)) prefs.hdrPaperWhiteNits = white[0];
            // Dragging reports a change every frame. Write the file once.
            if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
            if (ImGui.isItemHovered()) ImGui.setTooltip(I18n.get("flashbackexportextras.hdr_paper_white_tooltip"));

            int[] peak = {prefs.getHdrPeakBrightness()};
            if (ImGui.sliderInt(I18n.get("flashbackexportextras.hdr_peak_brightness"), peak, 500, 4000)) prefs.hdrPeakBrightness = peak[0];
            if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
            if (ImGui.isItemHovered()) ImGui.setTooltip(I18n.get("flashbackexportextras.hdr_peak_brightness_tooltip"));
        }

        String encoder = HdrEncoding.resolve(FlashbackExportBridge.videoEncoder(config), prefs.getVideoBitDepth());
        var family = HdrEncoding.Family.of(encoder);
        // 14 and 16-bit are always lossless. The depth note above explains it.
        if (family == null || family == HdrEncoding.Family.FFV1) return;
        ImGui.textWrapped(I18n.get("flashbackexportextras.hdr_encoder_used", encoder));
        if (family.preset) {
            String preset = prefs.getHdrQualityPreset();
            if (ImGui.beginCombo(I18n.get("flashbackexportextras.hdr_quality_preset"), preset)) {
                for (String candidate : FlashbackExportExtrasConfig.HDR_QUALITY_PRESETS) {
                    if (ImGui.selectable(candidate, candidate.equals(preset))) {
                        prefs.hdrQualityPreset = candidate;
                        FlashbackExportExtrasConfig.save();
                    }
                }
                ImGui.endCombo();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(I18n.get("flashbackexportextras.hdr_quality_preset_tooltip"));
            }
        }
        RateControlUi.render(prefs, family);
        if (family == HdrEncoding.Family.X264) {
            ImGui.textWrapped(I18n.get("flashbackexportextras.hdr_x264_note"));
        }
    }

    // === HDR video has its own rate control, so Flashback's unused bitrate controls are hidden ===

    @Unique
    private static boolean flashbackexportextras$ownRateControl() {
        return HdrExportState.isAvailable() && FlashbackExportExtrasConfig.INSTANCE.getExportMode().isHdrVideo();
    }

    @WrapOperation(method = "renderVideoOptions", at = @At(value = "INVOKE",
            target = "Limgui/moulberry90/ImGui;checkbox(Ljava/lang/String;Z)Z"), remap = false)
    private static boolean flashbackexportextras$hideMaximumBitrate(String label, boolean active, Operation<Boolean> original) {
        if (flashbackexportextras$ownRateControl() && label.equals(I18n.get("flashback.use_maximum_bitrate"))) return false;
        return original.call(label, active);
    }

    @WrapOperation(method = "renderVideoOptions", at = @At(value = "INVOKE",
            target = "Limgui/moulberry90/ImGui;inputText(Ljava/lang/String;Limgui/moulberry90/type/ImString;)Z"), remap = false)
    private static boolean flashbackexportextras$hideBitrate(String label, ImString value, Operation<Boolean> original) {
        if (flashbackexportextras$ownRateControl() && label.equals(I18n.get("flashback.bitrate"))) return false;
        return original.call(label, value);
    }

    /** Flashback renders this window every editor frame, even while it is closed. */
    @Inject(method = "render", at = @At("HEAD"), remap = false)
    private static void flashbackexportextras$renderFailure(CallbackInfo ci) {
        ExportFailureWindow.render();
    }

    // === Only the options scroll, so the start/queue buttons are always visible ===

    @Inject(method = "render", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/moulberry/flashback/editor/ui/ImGuiHelper;separatorWithText(Ljava/lang/String;)V"), remap = false)
    private static void flashbackexportextras$beginOptions(CallbackInfo ci) {
        ExportWindowLayout.beginOptions();
    }

    /** The first call belongs to the early return that closes the window. */
    @Inject(method = "render", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lcom/moulberry/flashback/editor/ui/ImGuiHelper;endPopupModalCloseable()V"), remap = false)
    private static void flashbackexportextras$endFooter(CallbackInfo ci) {
        ExportWindowLayout.endFooter();
    }

    // === Camera path options: injected before the start/queue buttons ===

    @Inject(method = "render",
            at = @At(value = "INVOKE",
                    target = "Limgui/moulberry90/ImGui;dummy(FF)V"),
            remap = false)
    private static void addCameraPathOptions(CallbackInfo ci) {
        ImGui.separator();

        boolean exportCam = FlashbackExportExtrasConfig.INSTANCE.exportCameraPath;
        if (ImGui.checkbox(I18n.get("flashbackexportextras.export_camera_path"), exportCam)) {
            FlashbackExportExtrasConfig.INSTANCE.exportCameraPath = !exportCam;
            FlashbackExportExtrasConfig.save();
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(I18n.get("flashbackexportextras.export_camera_path_tooltip"));
        }

        if (FlashbackExportExtrasConfig.INSTANCE.exportCameraPath) {
            CameraPathExporter.Format format = FlashbackExportExtrasConfig.INSTANCE.getCameraExportFormat();
            String formatLabel = switch (format) {
                case GLB -> I18n.get("flashbackexportextras.camera_format_glb");
                case USDA -> I18n.get("flashbackexportextras.camera_format_usda");
                case JSON -> I18n.get("flashbackexportextras.camera_format_json");
                case AFTER_EFFECTS_JSX -> I18n.get("flashbackexportextras.camera_format_after_effects_jsx");
                case FUSION_LUA -> I18n.get("flashbackexportextras.camera_format_fusion_lua");
            };
            if (ImGui.beginCombo(I18n.get("flashbackexportextras.camera_export_format"), formatLabel)) {
                for (CameraPathExporter.Format candidate : CameraPathExporter.Format.values()) {
                    String candidateLabel = switch (candidate) {
                        case GLB -> I18n.get("flashbackexportextras.camera_format_glb");
                        case USDA -> I18n.get("flashbackexportextras.camera_format_usda");
                        case JSON -> I18n.get("flashbackexportextras.camera_format_json");
                        case AFTER_EFFECTS_JSX -> I18n.get("flashbackexportextras.camera_format_after_effects_jsx");
                        case FUSION_LUA -> I18n.get("flashbackexportextras.camera_format_fusion_lua");
                    };
                    if (ImGui.selectable(candidateLabel, candidate == format)) {
                        FlashbackExportExtrasConfig.INSTANCE.cameraExportFormat = candidate;
                        FlashbackExportExtrasConfig.save();
                    }
                }
                ImGui.endCombo();
            }
            boolean rel = FlashbackExportExtrasConfig.INSTANCE.cameraPathRelativeOrigin;
            if (ImGui.checkbox(I18n.get("flashbackexportextras.relative_camera_path"), rel)) {
                FlashbackExportExtrasConfig.INSTANCE.cameraPathRelativeOrigin = !rel;
                FlashbackExportExtrasConfig.save();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(I18n.get("flashbackexportextras.relative_camera_path_tooltip"));
            }
        }
        ExportWindowLayout.endOptions();
    }
}
