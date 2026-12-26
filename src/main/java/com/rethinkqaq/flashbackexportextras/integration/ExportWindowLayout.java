package com.rethinkqaq.flashbackexportextras.integration;

import com.moulberry.flashback.editor.ui.ReplayUI;
import imgui.moulberry90.ImGui;
import imgui.moulberry90.flag.ImGuiChildFlags;

/**
 * Keeps Flashback's start and queue buttons in view. The export window fits its content, so a long list of
 * options made the whole window scroll. Here only the options scroll, and the buttons stay below them.
 */
public final class ExportWindowLayout {
    private static final float MIN_OPTIONS_HEIGHT = 80;
    /** Height of everything below the options, measured in the previous frame. */
    private static float footerHeight;
    private static float footerStart;

    private ExportWindowLayout() {}

    public static void beginOptions() {
        float scale = ReplayUI.getUiScale();
        var style = ImGui.getStyle();
        // The spacer and the buttons, until the first frame has been measured.
        if (footerHeight <= 0) footerHeight = 35 * scale + 2 * style.getItemSpacingY();
        // ImGui limits a self-sizing window to this height.
        float window = ImGui.getMainViewport().getWorkSizeY() - 2 * style.getDisplaySafeAreaPaddingY();
        float available = window - ImGui.getCursorPosY() - style.getWindowPaddingY() - footerHeight;
        ImGui.setNextWindowSizeConstraints(0, 0, Float.MAX_VALUE, Math.max(MIN_OPTIONS_HEIGHT * scale, available));
        ImGui.beginChild("##feeOptions", 0, 0, ImGuiChildFlags.AutoResizeX | ImGuiChildFlags.AutoResizeY);
    }

    public static void endOptions() {
        ImGui.endChild();
        footerStart = ImGui.getCursorPosY();
    }

    public static void endFooter() {
        footerHeight = ImGui.getCursorPosY() - footerStart;
    }
}
