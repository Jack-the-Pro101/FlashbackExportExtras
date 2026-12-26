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
package com.rethinkqaq.flashbackexportextras;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class LanguageFileTest {
    private static JsonObject read(String language) throws Exception {
        try (var stream = LanguageFileTest.class.getResourceAsStream(
                "/assets/flashbackexportextras/lang/" + language + ".json")) {
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    /** Minecraft formats every string, so a bare percent sign shows up as "Format error". */
    @Test void translationsMatchAndFormat() throws Exception {
        var english = read("en_us");
        var chinese = read("zh_cn");
        assertEquals(english.keySet(), chinese.keySet());
        for (String key : english.keySet()) {
            String first = assertDoesNotThrow(() -> String.format(english.get(key).getAsString(), "a", "b"), key);
            String second = assertDoesNotThrow(() -> String.format(chinese.get(key).getAsString(), "a", "b"), key);
            assertFalse(first.isBlank() || second.isBlank(), key);
        }
    }
}
