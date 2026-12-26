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

import com.rethinkqaq.flashbackexportextras.FlashbackExportExtras;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;

/** Reads HDR Mod's live settings, and changes some of them in memory while an export runs. */
public final class HdrModSettings implements AutoCloseable {
    private static boolean warned;

    private final List<Runnable> restore = new ArrayList<>();

    private HdrModSettings() {}

    /** The current state of the HDR switch, which players can flip in game. */
    public static boolean hdrEnabled() {
        try {
            Object config = config();
            return config.getClass().getField("enableHDR").getBoolean(config);
        } catch (InvocationTargetException notRegisteredYet) {
            return false;
        } catch (ReflectiveOperationException | LinkageError unknownRelease) {
            if (!warned) FlashbackExportExtras.LOGGER.warn("Could not read HDR Mod's settings, assuming HDR is on", unknownRelease);
            warned = true;
            return true;
        }
    }

    /**
     * HDR Mod 3.3 converts every Flashback download to 16-bit PQ by default. Our exports read the
     * render target themselves, and SDR EXR needs Flashback's regular 8-bit download, so that hook
     * is off while such a job runs. Plain video exports keep it.
     *
     * @param paperWhite nits for shader packs to assume in an HDR10 export, or 0 to keep the display's
     * @return null when there is nothing to change, which try-with-resources accepts
     */
    public static HdrModSettings duringExport(boolean ownExport, float paperWhite, float peak) {
        if (!ownExport || !net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("hdr_mod")) return null;
        var settings = new HdrModSettings();
        try {
            Object config = config();
            settings.set(config, "enableFlashbackHDRVideoExport", false);
            if (paperWhite > 0) {
                // Packs scale and tone map for these values, so they must match the encoded video.
                for (String name : new String[]{"uiBrightness", "hudBrightness", "customGamePaperWhiteBrightness"})
                    settings.set(config, name, paperWhite);
                settings.set(config, "customGamePeakBrightness", peak);
            }
        } catch (ReflectiveOperationException | LinkageError failure) {
            FlashbackExportExtras.LOGGER.warn("Could not adjust HDR Mod for this export", failure);
        }
        return settings;
    }

    private void set(Object config, String name, Object value) throws IllegalAccessException {
        Field field;
        try {
            field = config.getClass().getField(name);
        } catch (NoSuchFieldException otherRelease) {
            return;
        }
        Object previous = field.get(config);
        field.set(config, value);
        restore.add(() -> {
            try {
                field.set(config, previous);
            } catch (IllegalAccessException impossible) {
                throw new IllegalStateException(impossible);
            }
        });
    }

    private static Object config() throws ReflectiveOperationException {
        Object holder = Class.forName("me.shedaniel.autoconfig.AutoConfig").getMethod("getConfigHolder", Class.class)
                .invoke(null, Class.forName("xyz.rrtt217.HDRMod.config.HDRModConfig"));
        return Class.forName("me.shedaniel.autoconfig.ConfigHolder").getMethod("getConfig").invoke(holder);
    }

    @Override public void close() {
        restore.forEach(Runnable::run);
        restore.clear();
    }
}
