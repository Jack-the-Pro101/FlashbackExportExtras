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

/** The output could not be written. The game itself is fine, so the export ends with a message. */
public final class ExportFailedException extends IllegalStateException {
    public ExportFailedException(String message) { super(message); }
    public ExportFailedException(String message, Throwable cause) { super(message, cause); }

    /** True when a failed job may end with a message, false for errors that must reach the game. */
    public static boolean isRecoverable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof ExportFailedException || cause instanceof java.io.IOException) return true;
        return false;
    }

    /** The most specific explanation in the chain. */
    public static String explain(Throwable failure) {
        String message = null;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String text = cause.getMessage();
            // Wrappers repeat their cause as "java.io.IOException: ...".
            if (text == null || cause.getCause() != null && text.equals(cause.getCause().toString())) continue;
            // File system exceptions only name the file.
            message = cause instanceof java.nio.file.FileSystemException ? cause.getClass().getSimpleName() + ": " + text : text;
            // FFmpeg's own words come with this one. The broken pipe below it says less.
            if (text.startsWith("FFmpeg ") || text.startsWith("Could not start FFmpeg")) break;
        }
        return message == null ? failure.toString() : message;
    }
}
