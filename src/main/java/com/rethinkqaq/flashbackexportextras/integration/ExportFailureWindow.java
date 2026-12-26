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

import imgui.moulberry90.ImGui;
import imgui.moulberry90.flag.ImGuiCond;
import imgui.moulberry90.flag.ImGuiWindowFlags;
import net.minecraft.client.resources.language.I18n;

/** Tells the user why an export stopped, in the replay editor, until dismissed. */
public final class ExportFailureWindow {
    private static final String ID = "###FlashbackExportExtrasFailure";
    private static String message;

    private ExportFailureWindow() {}

    public static void show(String reason) { message = reason; }

    /** Runs once per editor frame, outside any other window. */
    public static void render() {
        if (message == null) return;
        var viewport = ImGui.getMainViewport();
        ImGui.setNextWindowPos(viewport.getCenterX(), viewport.getCenterY(), ImGuiCond.Appearing, 0.5f, 0.5f);
        ImGui.openPopup(ID);
        if (!ImGui.beginPopupModal(I18n.get("flashbackexportextras.export_failed") + ID,
                ImGuiWindowFlags.AlwaysAutoResize | ImGuiWindowFlags.NoSavedSettings)) return;
        ImGui.pushTextWrapPos(ImGui.getFontSize() * 40);
        // FFmpeg output may contain percent signs, which the formatting text calls would interpret.
        ImGui.textUnformatted(message);
        ImGui.spacing();
        ImGui.textUnformatted(I18n.get("flashbackexportextras.export_failed_log"));
        ImGui.popTextWrapPos();
        ImGui.separator();
        if (ImGui.button(I18n.get("flashbackexportextras.close"))) {
            message = null;
            ImGui.closeCurrentPopup();
        }
        ImGui.endPopup();
    }
}
