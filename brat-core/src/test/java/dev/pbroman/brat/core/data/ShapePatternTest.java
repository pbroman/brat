/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import java.util.List;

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
    void fieldOf_dropsOneOptionalSuffix() {
        // when / then
        assertThat(ShapePattern.fieldOf("nickname?")).isEqualTo("nickname");
        assertThat(ShapePattern.fieldOf("nickname")).isEqualTo("nickname");
        assertThat(ShapePattern.fieldOf("a?b??")).isEqualTo("a?b?");
    }
}
