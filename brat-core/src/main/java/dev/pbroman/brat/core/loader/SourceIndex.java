/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Where every value in a document was written, keyed by its JSON Pointer.
 * <p>
 * Keyed by pointer ({@code /requests/0/name}) rather than by a dotted path deliberately: Jackson
 * renders its own binding-error paths this way, so an error can be looked up without translating
 * between two spellings — and translating is exactly where an index quietly stops matching.
 * <p>
 * Built while converting the composed node tree, because that is the only point at which both the
 * structure and the source marks are in hand: Jackson binds a synthesized in-memory tree and its own
 * reported locations refer to something the author never wrote.
 * <p>
 * Package-private: it exists to build error messages, and nothing outside the loader consumes it. A
 * UI mapping an error back to an editor location is the plausible future consumer, and is when to
 * widen it — not before.
 */
final class SourceIndex {

    private final Map<String, SourcePosition> positions;

    /**
     * Constructs an index over the positions gathered during conversion.
     *
     * @param positions position by JSON Pointer; must not be {@code null}; copied
     */
    public SourceIndex(Map<String, SourcePosition> positions) {
        this.positions = positions == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(positions));
    }

    /**
     * The position of the value at {@code pointer}.
     *
     * @param pointer a JSON Pointer, e.g. {@code /requests/0/name}, or {@code null}
     * @return the position, or empty if the pointer is {@code null} or the document held nothing
     *         there — a caller must be able to report an error it cannot place, since a missing
     *         position is worth less than a missing error
     */
    public Optional<SourcePosition> at(String pointer) {
        return Optional.ofNullable(positions.get(pointer));
    }

    /**
     * Every position in the index, in its order — for building the index of a document derived from this
     * one.
     *
     * @return position by JSON Pointer, unmodifiable; never {@code null}
     */
    public Map<String, SourcePosition> asMap() {
        return positions;
    }

    /**
     * The position of a value at or below {@code pointer} that the loader carried there from somewhere
     * else — one whose position has a {@linkplain SourcePosition#via() chain}. Where there are several, it
     * is the first in the index's own order, which is not document order once values have been carried:
     * which one is named is unspecified.
     *
     * @param pointer a JSON Pointer; {@code ""} for the whole document
     * @return that value's position, or empty when every value there sits where it was written
     */
    public Optional<SourcePosition> firstCarriedAtOrBelow(String pointer) {
        for (var entry : positions.entrySet()) {
            var key = entry.getKey();
            var atOrBelow = key.equals(pointer) || key.startsWith(pointer + "/");
            if (atOrBelow && !entry.getValue().via().isEmpty()) {
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
    }
}
