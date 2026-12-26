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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Checks the FFmpeg on the PATH. Flashback lists the encoders of its own bundled
 * build, which can differ from the external one that performs HDR exports.
 */
public final class FfmpegProbe {
    /**
     * @param encoders  pixel formats by encoder name, empty when FFmpeg could not be run
     * @param mastering whether HDR10 display metadata can be attached, which needs a recent FFmpeg
     */
    public record Result(Map<String, Set<String>> encoders, boolean mastering) {
        public boolean found() { return !encoders.isEmpty(); }
        public boolean has(String encoder) { return encoders.containsKey(encoder); }

        /** Builds differ, for example in 10-bit x264 and 12-bit x265. An unlisted answer counts as support. */
        public boolean writes(String encoder, String pixelFormat) {
            var formats = encoders.getOrDefault(encoder, Set.of());
            return formats.isEmpty() || formats.contains(pixelFormat);
        }
    }

    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final Pattern ENCODER = Pattern.compile("^ [VAS][A-Z.]{5} (\\S+)", Pattern.MULTILINE);
    private static final Pattern FORMATS = Pattern.compile("Supported pixel formats:([^\\r\\n]+)");
    private static CompletableFuture<Result> check;
    private static long started;

    private FfmpegProbe() {}

    /** Never blocks. Returns null until the first check completes, and looks again if FFmpeg was missing. */
    public static synchronized Result poll() {
        boolean retry = check != null && check.isDone() && !check.join().found()
                && System.nanoTime() - started > RETRY_NANOS;
        if (check == null || retry) {
            Result previous = retry ? check.join() : null;
            started = System.nanoTime();
            check = CompletableFuture.supplyAsync(FfmpegProbe::run);
            return previous;
        }
        return check.getNow(null);
    }

    private static Result run() {
        try {
            var encoders = new HashMap<String, Set<String>>();
            for (String name : parseEncoders(output("-encoders"))) {
                encoders.put(name, HdrEncoding.Family.of(name) == null
                        ? Set.of() : parseFormats(output("-h", "encoder=" + name)));
            }
            return new Result(Map.copyOf(encoders), output("-h", "long").contains("-mastering_display"));
        } catch (IOException | RuntimeException missing) {
            return new Result(Map.of(), false);
        }
    }

    private static String output(String... arguments) throws IOException {
        var command = new ArrayList<>(List.of("ffmpeg", "-hide_banner"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            process.getOutputStream().close();
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } finally {
            process.destroy();
        }
    }

    static Set<String> parseEncoders(String listing) {
        return ENCODER.matcher(listing).results().map(match -> match.group(1))
                .filter(name -> !name.equals("=")).collect(Collectors.toUnmodifiableSet());
    }

    static Set<String> parseFormats(String help) {
        var match = FORMATS.matcher(help);
        return match.find() ? Set.of(match.group(1).trim().split("\\s+")) : Set.of();
    }
}
