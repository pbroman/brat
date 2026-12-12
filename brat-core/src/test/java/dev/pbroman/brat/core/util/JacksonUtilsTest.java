/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JacksonUtilsTest {

    private static Map<String, Object> object(Object... keysAndValues) {
        var object = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            object.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return object;
    }

    @Test
    void toJson_writesCompactWithKeysInIterationOrder() {
        // given
        var value = object("z", "last", "a", List.of(1, true), "m", null);

        // when / then
        assertThat(JacksonUtils.toJson(value, false)).isEqualTo("{\"z\":\"last\",\"a\":[1,true],\"m\":null}");
    }

    @Test
    void toJson_writesADecimalInPlainNotationWithItsDigits() {
        // when / then
        assertThat(JacksonUtils.toJson(List.of(new BigDecimal("9.90"), new BigDecimal("1e3")), false))
                .isEqualTo("[9.90,1000]");
    }

    @Test
    void toJson_escapesOnlyWhatJsonRequires() {
        // when / then
        assertThat(JacksonUtils.toJson("say \"grün\"", false)).isEqualTo("\"say \\\"grün\\\"\"");
    }

    @Test
    void toJson_writesNullAsJsonNull() {
        // when / then
        assertThat(JacksonUtils.toJson(null, false)).isEqualTo("null");
    }

    @Test
    void toJson_putsEachFieldAndArrayEntryOnItsOwnLineWhenPretty() {
        // given
        var value = object("name", "alice", "roles", List.of("admin", "dev"));

        // when
        var lines = JacksonUtils.toJson(value, true).lines().toList();

        // then
        assertThat(lines).hasSize(7);
        assertThat(lines.get(1)).startsWith("  \"name\"");
        assertThat(lines.get(3)).isEqualTo("    \"admin\",");
    }

    @Test
    void toJson_throwsForAValueWithNoJsonFormNamingItsType() {
        // given
        var value = object("nested", List.of(new StringBuilder("x")));

        // when / then
        assertThatThrownBy(() -> JacksonUtils.toJson(value, false))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("java.lang.StringBuilder");
    }

    @Test
    void pointerToken_escapesTildeThenSlash() {
        // when / then - "~1" written as a key must not turn into "/"
        assertThat(JacksonUtils.pointerToken("a/b")).isEqualTo("a~1b");
        assertThat(JacksonUtils.pointerToken("c~d")).isEqualTo("c~0d");
        assertThat(JacksonUtils.pointerToken("~1")).isEqualTo("~01");
        assertThat(JacksonUtils.pointerToken("plain")).isEqualTo("plain");
    }

    @Test
    void toJson_throwsForAMapWithANullKey() {
        // given
        var value = new HashMap<String, Object>();
        value.put(null, "x");

        // when / then
        assertThatThrownBy(() -> JacksonUtils.toJson(List.of(value), false))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("null key");
    }
}
