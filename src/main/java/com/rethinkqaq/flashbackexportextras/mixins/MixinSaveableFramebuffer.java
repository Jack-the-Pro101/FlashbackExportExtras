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

import com.moulberry.flashback.exporting.SaveableFramebuffer;
import com.rethinkqaq.flashbackexportextras.integration.DownloadTag;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Carry the capture identity across the upstream asynchronous readback. */
@Mixin(value = SaveableFramebuffer.class, remap = false)
public abstract class MixinSaveableFramebuffer implements DownloadTag {
    @Unique private Consumer<Object> feeDownload;

    @Override public void flashbackexportextras$onDownload(Consumer<Object> callback) {
        if (feeDownload != null) throw new IllegalStateException("Framebuffer still in use");
        feeDownload = callback;
    }

    @Inject(method = "finishDownload", at = @At("RETURN"), remap = false)
    private void flashbackexportextras$downloaded(CallbackInfoReturnable<?> result) {
        if (feeDownload != null && result.getReturnValue() != null) {
            feeDownload.accept(result.getReturnValue());
            feeDownload = null;
        }
    }
}
