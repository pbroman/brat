/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.ShapePattern;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class YamlTreeUtilsTest {

    @Test
    void first_givesThePointerOfTheFirstValueInDocumentOrder() {
        // given
        var tree = new LinkedHashMap<String, Object>();
        tree.put("a", List.of("x", "hit"));
        tree.put("b/c", "hit");

        // when
        var result = YamlTreeUtils.first(tree, "hit"::equals);

        // then
        assertThat(result).contains(new YamlTreeUtils.Match("/a/1", "hit"));
    }

    @Test
    void first_escapesKeysInThePointer() {
        // given
        var tree = Map.of("b/c~d", "hit");

        // then
        assertThat(YamlTreeUtils.first(tree, "hit"::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/b~1c~0d");
    }

    @Test
    void first_testsAMapOrListBeforeWhatItHolds() {
        // given
        var inner = Map.of("x", Map.of());

        // then
        assertThat(YamlTreeUtils.first(Map.of("a", inner), Map.class::isInstance))
                .map(YamlTreeUtils.Match::pointer)
                .contains("");
        assertThat(YamlTreeUtils.first(inner, Map.of()::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/x");
    }

    @Test
    void first_isEmptyWhenNothingMatchesOrTheTreeIsNull() {
        // then
        assertThat(YamlTreeUtils.first(Map.of("a", List.of(1, 2)), "hit"::equals))
                .isEmpty();
        assertThat(YamlTreeUtils.first(null, "hit"::equals)).isEmpty();
    }

    @Test
    void first_passesNullValuesToTheTest() {
        // given
        var tree = new LinkedHashMap<String, Object>();
        tree.put("a", Arrays.asList("x", null));

        // then
        assertThat(YamlTreeUtils.first(tree, value -> value == null))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/a/1");
    }

    @Test
    void first_testsAPatternBeforeItsContentAndGivesBothItsPointer() {
        // given
        var pattern = new ShapePattern(ShapePattern.Kind.EACH, List.of(Map.of("sku", "hit")));
        var tree = Map.of("items", pattern);

        // then
        assertThat(YamlTreeUtils.first(tree, ShapePattern.class::isInstance))
                .contains(new YamlTreeUtils.Match("/items", pattern));
        assertThat(YamlTreeUtils.first(tree, List.class::isInstance))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/items");
        assertThat(YamlTreeUtils.first(tree, "hit"::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/items/0/sku");
    }
}
