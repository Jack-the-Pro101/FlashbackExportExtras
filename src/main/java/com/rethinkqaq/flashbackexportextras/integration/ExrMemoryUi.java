package com.rethinkqaq.flashbackexportextras.integration;

import com.moulberry.flashback.configuration.FlashbackConfigV1;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig;
import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig.ExrColorEncoding;
import com.rethinkqaq.flashbackexportextras.exporting.ExportFailedException;
import com.rethinkqaq.flashbackexportextras.exporting.ExrConcurrencyPolicy;
import com.rethinkqaq.flashbackexportextras.exporting.HdrExportState;
import imgui.moulberry90.ImGui;
import net.minecraft.client.resources.language.I18n;

import java.util.concurrent.TimeUnit;

/** The memory share for EXR encoding, with the thread count it gives at the moment. */
public final class ExrMemoryUi {
    private static final long REFRESH = TimeUnit.SECONDS.toNanos(1);
    private static long available;
    private static long read;

    private ExrMemoryUi() {}

    public static void render(FlashbackExportExtrasConfig prefs, FlashbackConfigV1.SubcategoryInternalExport input) {
        int[] percent = {prefs.getExrMemoryPercent()};
        if (ImGui.sliderInt(I18n.get("flashbackexportextras.exr_memory"), percent,
                FlashbackExportExtrasConfig.MIN_EXR_MEMORY_PERCENT, FlashbackExportExtrasConfig.MAX_EXR_MEMORY_PERCENT,
                "%d%%")) prefs.exrMemoryPercent = percent[0];
        // Dragging reports a change every frame. Write the file once.
        if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
        if (ImGui.isItemHovered()) ImGui.setTooltip(I18n.get("flashbackexportextras.exr_memory_tooltip"));

        int width = input.resolution[0], height = input.resolution[1];
        if (width < 1 || height < 1) return;
        long now = System.nanoTime();
        if (read == 0 || now - read > REFRESH) {
            available = ExrConcurrencyPolicy.freeMemory();
            read = now;
        }
        boolean linear = prefs.getExrColorEncoding() != ExrColorEncoding.SDR && HdrExportState.isAvailable();
        String status;
        try {
            var plan = ExrConcurrencyPolicy.calculate(width, height, linear, prefs.getExrCompression(),
                    prefs.exrMaxThreads, prefs.getExrMemoryPercent(), Runtime.getRuntime().availableProcessors(), available);
            status = I18n.get("flashbackexportextras.exr_memory_threads", plan.workers(), plan.workersWithoutMemoryLimit());
        } catch (ExportFailedException insufficient) {
            status = I18n.get("flashbackexportextras.exr_memory_insufficient");
        } catch (ArithmeticException tooLarge) {
            return;
        }
        ImGui.textWrapped(status);
    }
}
