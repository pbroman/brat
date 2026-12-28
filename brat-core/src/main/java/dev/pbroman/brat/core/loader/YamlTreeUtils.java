/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.util.JacksonUtils;

/**
 * Static helpers over a converted YAML tree: maps, lists, scalars and patterns as {@link YamlComposer}
 * produces them.
 */
final class YamlTreeUtils {

    private YamlTreeUtils() {
        // static helpers only
    }

    /**
     * A value found in a tree, and where.
     *
     * @param pointer the value's JSON Pointer, {@code ""} for the root; never {@code null}
     * @param value the value; {@code null} only when a {@code null} was what was looked for
     */
    record Match(String pointer, Object value) {}

    /**
     * Finds the first value in {@code tree} that {@code test} accepts, in document order — depth first, a
     * map's values in its keys' order, a list's items by index — testing a map, a list or a
     * {@link ShapePattern} before what it holds. A pattern's content has the pattern's own pointer.
     *
     * @param tree the tree to search, or {@code null}
     * @param test what to look for; must not be {@code null}
     * @return the first value accepted, with its pointer; empty when there is none
     */
    static Optional<Match> first(Object tree, Predicate<Object> test) {
        return first(tree, "", test);
    }

    private static Optional<Match> first(Object node, String pointer, Predicate<Object> test) {
        if (test.test(node)) {
            return Optional.of(new Match(pointer, node));
        }
        if (node instanceof ShapePattern pattern) {
            return first(pattern.content(), pointer, test);
        }
        if (node instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                var found = first(
                        entry.getValue(),
                        pointer + "/" + JacksonUtils.pointerToken(String.valueOf(entry.getKey())),
                        test);
                if (found.isPresent()) {
                    return found;
                }
            }
        } else if (node instanceof List<?> list) {
            for (var i = 0; i < list.size(); i++) {
                var found = first(list.get(i), pointer + "/" + i, test);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }
}
