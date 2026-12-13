/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Set;

/**
 * A YAML document in the shape Jackson binds, together with an index of where every value was written
 * — the value that passes between the two YAML engines the loader uses.
 * <p>
 * Produced by {@link YamlComposer}, which is where the reason for two engines is explained.
 *
 * @param root the converted document: a {@code Map<String, Object>} for a mapping document, a
 *        {@code List<Object>} for a sequence, or a scalar. Never {@code null}
 * @param positions where each value sat, keyed by JSON Pointer
 * @param writtenNulls the pointers of the values written as a null ({@code null}, {@code ~}), as against
 *        left empty; never {@code null}, empty for a document not built by {@link YamlComposer}
 */
record YamlDocument(Object root, SourceIndex positions, Set<String> writtenNulls) {

    /**
     * A document with no null written out, as a document not composed from text has none.
     *
     * @param root the converted document
     * @param positions where each value sat, keyed by JSON Pointer
     */
    YamlDocument(Object root, SourceIndex positions) {
        this(root, positions, Set.of());
    }
}
