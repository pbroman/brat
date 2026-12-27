/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.util.stream.Stream;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonPathUtilsTest {

    static Stream<Arguments> fields() {
        return Stream.of(
                Arguments.of("address", "$.address"),
                Arguments.of("zip_2", "$.zip_2"),
                Arguments.of("created-at", "$.created-at"),
                Arguments.of("1", "$.1"),
                Arguments.of("first name", "$['first name']"),
                Arguments.of("a.b", "$['a.b']"),
                Arguments.of("größe", "$['größe']"),
                Arguments.of("", "$['']"),
                Arguments.of("it's", "$['it\\'s']"),
                Arguments.of("a\\b", "$['a\\\\b']"),
                Arguments.of("a\nb\r\tc", "$['a\\nb\\r\\tc']"),
                Arguments.of("a" + (char) 0x1b + "[31m", "$['a\\u001b[31m']"),
                Arguments.of("a" + (char) 0x85 + "b", "$['a\\u0085b']"),
                Arguments.of("a" + (char) 0x2028 + (char) 0x2029, "$['a\\u2028\\u2029']"));
    }

    @ParameterizedTest
    @MethodSource("fields")
    void field_usesADotForAPlainKeyAndBracketsOtherwise(String key, String expected) {
        // when / then
        assertThat(JsonPathUtils.field("$", key)).isEqualTo(expected);
    }

    @Test
    void element_putsTheIndexInBrackets() {
        // when / then
        assertThat(JsonPathUtils.element("$.items", 0)).isEqualTo("$.items[0]");
    }

    @Test
    void stepsChain() {
        // when / then
        assertThat(JsonPathUtils.field(
                        JsonPathUtils.element(JsonPathUtils.field(JsonPathUtils.ROOT, "items"), 2), "id"))
                .isEqualTo("$.items[2].id");
    }

    @Test
    void field_throwsForNull() {
        // when / then
        assertThatThrownBy(() -> JsonPathUtils.field(null, "a")).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> JsonPathUtils.field("$", null)).isInstanceOf(BratException.class);
    }

    @Test
    void element_throwsForANullParent() {
        // when / then
        assertThatThrownBy(() -> JsonPathUtils.element(null, 0)).isInstanceOf(BratException.class);
    }
}
