/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.data.ShapePattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Assertions on composed YAML trees, for tests that compare a tree with one read back from printed text.
 */
final class TreeAssertions {

    private TreeAssertions() {
        // static helpers only
    }

    /**
     * Asserts that {@code actual} is the same tree as {@code expected}: mappings with the same keys in the same
     * order, lists of the same length, patterns of the same kind, and leaves equal — numbers by value, so
     * {@code 1E+3} matches {@code 1000}.
     *
     * @param actual the tree under test
     * @param expected the tree it should be
     */
    static void assertSameTree(Object actual, Object expected) {
        assertSameTree(actual, expected, "");
    }

    private static void assertSameTree(Object actual, Object expected, String pointer) {
        if (expected instanceof ShapePattern pattern) {
            assertThat(actual).as(pointer).isInstanceOf(ShapePattern.class);
            var actualPattern = (ShapePattern) actual;
            assertThat(actualPattern.kind()).as(pointer).isEqualTo(pattern.kind());
            assertSameTree(actualPattern.content(), pattern.content(), pointer);
        } else if (expected instanceof Map<?, ?> map) {
            assertThat(actual).as(pointer).isInstanceOf(Map.class);
            var actualMap = (Map<?, ?>) actual;
            assertThat(new ArrayList<Object>(actualMap.keySet()))
                    .as(pointer)
                    .containsExactlyElementsOf(new ArrayList<Object>(map.keySet()));
            for (var entry : map.entrySet()) {
                assertSameTree(actualMap.get(entry.getKey()), entry.getValue(), pointer + "/" + entry.getKey());
            }
        } else if (expected instanceof List<?> list) {
            assertThat(actual).as(pointer).isInstanceOf(List.class);
            var actualList = (List<?>) actual;
            assertThat(actualList).as(pointer).hasSameSizeAs(list);
            for (var i = 0; i < list.size(); i++) {
                assertSameTree(actualList.get(i), list.get(i), pointer + "/" + i);
            }
        } else if (expected instanceof BigDecimal number) {
            assertThat(actual).as(pointer).isInstanceOf(BigDecimal.class);
            assertThat((BigDecimal) actual).as(pointer).isEqualByComparingTo(number);
        } else {
            assertThat(actual).as(pointer).isEqualTo(expected);
        }
    }
}
