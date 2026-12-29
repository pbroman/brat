/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.ShapePattern.Kind;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShapePatternTest {

    @Test
    void withContent_keepsTheKindAndLeavesTheOriginalAlone() {
        // given
        var pattern = new ShapePattern(Kind.EACH, List.of("a"));

        // when
        var result = pattern.withContent(List.of("b"));

        // then
        assertThat(result).isEqualTo(new ShapePattern(Kind.EACH, List.of("b")));
        assertThat(pattern.content()).isEqualTo(List.of("a"));
    }

    @Test
    void toString_isTheTagAndWhatItHolds() {
        // then
        assertThat(new ShapePattern(Kind.IS, "number")).hasToString("!is number");
        assertThat(new ShapePattern(Kind.ONE_OF, List.of(1, 2))).hasToString("!oneOf [1, 2]");
        assertThat(new ShapePattern(Kind.ANY, null)).hasToString("!any");
    }

    @Test
    void isLongForm_isAMappingWithAKeyOfTheLongForm() {
        // when / then
        assertThat(ShapePattern.isLongForm(Map.of("func", "isUuid"))).isTrue();
        assertThat(ShapePattern.isLongForm(Map.of("b", 5))).isTrue();
        assertThat(ShapePattern.isLongForm(Map.of("args", Map.of(), "greaterThan", 5)))
                .isTrue();
    }

    @Test
    void isLongForm_isNotAMappingOfAFuncsNameOrAnEmptyOne() {
        // when / then
        assertThat(ShapePattern.isLongForm(Map.of("greaterThan", 18))).isFalse();
        assertThat(ShapePattern.isLongForm(Map.of("contains", Map.of("func", 1))))
                .isFalse();
        assertThat(ShapePattern.isLongForm(Map.of())).isFalse();
    }

    @Test
    void fieldOf_dropsOneOptionalSuffix() {
        // when / then
        assertThat(ShapePattern.fieldOf("nickname?")).isEqualTo("nickname");
        assertThat(ShapePattern.fieldOf("nickname")).isEqualTo("nickname");
        assertThat(ShapePattern.fieldOf("a?b??")).isEqualTo("a?b?");
    }
}
