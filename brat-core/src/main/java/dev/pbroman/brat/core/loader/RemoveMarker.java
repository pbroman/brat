/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

/**
 * The value a suite document's {@code !remove} tag stands for: an instruction to a merge to delete the
 * key it sits under, never a value that is bound or sent.
 * <p>
 * It exists only between composing a suite document and binding it. Every merge consumes the markers
 * that find a key to delete, and the loader rejects any that survive before binding.
 */
enum RemoveMarker {

    /** The one marker. */
    INSTANCE;

    /** The tag a suite document writes the marker with. */
    static final String TAG = "!remove";

    /**
     * Renders the marker as the tag that produced it.
     *
     * @return {@code !remove}
     */
    @Override
    public String toString() {
        return TAG;
    }
}
