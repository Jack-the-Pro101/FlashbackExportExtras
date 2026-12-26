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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtrasConfig;
import com.rethinkqaq.flashbackexportextras.exporting.HdrEncoding.Family;
import com.rethinkqaq.flashbackexportextras.exporting.RateControl;
import com.rethinkqaq.flashbackexportextras.exporting.RateControl.Mode;
import com.rethinkqaq.flashbackexportextras.exporting.RateControl.Scale;
import imgui.moulberry90.ImGui;
import imgui.moulberry90.flag.ImGuiSelectableFlags;
import imgui.moulberry90.flag.ImGuiTableFlags;
import imgui.moulberry90.type.ImInt;
import net.minecraft.client.resources.language.I18n;

/** OBS-style rate control for one encoder: a mode, then only the settings that mode uses. */
public final class RateControlUi {
    private RateControlUi() {}

    private static String text(String key, Object... arguments) {
        return I18n.get("flashbackexportextras." + key, arguments);
    }

    /** "Constant QP" is a different thing in software, where it is called CRF. */
    private static String label(Family family, Mode mode) {
        return text(mode == Mode.CQP && family.usesCrf() ? "rate_crf" : "rate_" + mode.name().toLowerCase(java.util.Locale.ROOT));
    }

    public static void render(FlashbackExportExtrasConfig prefs, Family family) {
        var settings = prefs.hdrRate(family);
        Mode mode = settings.mode(family);
        if (ImGui.beginCombo(text("rate_control"), label(family, mode))) {
            for (Mode candidate : Mode.values()) {
                if (!family.modes.contains(candidate)) continue;
                if (ImGui.selectable(label(family, candidate), candidate == mode)) {
                    settings.mode = candidate;
                    FlashbackExportExtrasConfig.save();
                }
            }
            ImGui.endCombo();
        }
        mode = settings.mode(family);
        ImGui.textWrapped(text(family == Family.PRORES ? "rate_prores_hint"
                : "rate_" + mode.name().toLowerCase(java.util.Locale.ROOT) + "_hint"));

        if (mode.usesBitrate()) {
            var bitrate = new ImInt(settings.bitrate(family));
            if (ImGui.inputInt(text("rate_bitrate"), bitrate, 5, 20)) settings.bitrate = bitrate.get();
            if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
        }
        if (mode == Mode.CQVBR || mode == Mode.VBR && family.limitsVbr()) {
            var maximum = new ImInt(settings.maxBitrate(family));
            if (ImGui.inputInt(text("rate_max_bitrate"), maximum, 5, 20)) settings.maxBitrate = maximum.get();
            if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
            if (mode == Mode.VBR && settings.maxBitrate(family) < settings.bitrate(family))
                ImGui.textWrapped(text("rate_max_too_low"));
        }
        Scale scale = family.scale(mode);
        if (scale == null) return;
        int[] quality = {settings.quality(family, mode)};
        if (ImGui.sliderInt(text("rate_quality"), quality, scale.min(), scale.max())) settings.setQuality(mode, scale.clamp(quality[0]));
        if (ImGui.isItemDeactivatedAfterEdit()) FlashbackExportExtrasConfig.save();
        ImGui.textWrapped(text(scale.higherIsBetter() ? "rate_higher_better" : "rate_lower_better", scale.best(), scale.worst()));
        table(settings, family, mode);
    }

    /** What to enter for the same picture on every encoder. The current encoder's values can be clicked. */
    private static void table(RateControl.Settings settings, Family current, Mode mode) {
        if (!ImGui.beginTable("##feeQuality", 1 + Scale.LEVELS.length,
                ImGuiTableFlags.Borders | ImGuiTableFlags.RowBg | ImGuiTableFlags.SizingStretchProp)) return;
        ImGui.tableSetupColumn(text("rate_table_encoder"));
        for (String level : Scale.LEVELS) ImGui.tableSetupColumn(text("rate_level_" + level));
        ImGui.tableHeadersRow();
        int selected = settings.quality(current, mode);
        for (Family family : Family.values()) {
            Scale scale = family.scale(mode);
            if (scale == null) continue;
            ImGui.tableNextRow();
            ImGui.tableNextColumn();
            if (family == current) ImGui.text("> " + family.label);
            else ImGui.textDisabled(family.label);
            for (int value : scale.levels()) {
                ImGui.tableNextColumn();
                String shown = (scale.measured() ? "" : "~") + value;
                if (family != current) {
                    ImGui.textDisabled(shown);
                // By default a click would close the popup it is in: the whole export window.
                } else if (ImGui.selectable(shown + "##level" + value, value == selected,
                        ImGuiSelectableFlags.DontClosePopups)) {
                    settings.setQuality(mode, value);
                    FlashbackExportExtrasConfig.save();
                }
            }
        }
        ImGui.endTable();
        ImGui.textWrapped(text(mode == Mode.CQVBR ? "rate_table_note_amf" : "rate_table_note"));
    }
}
