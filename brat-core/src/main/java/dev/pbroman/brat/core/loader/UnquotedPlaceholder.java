/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

/**
 * A placeholder written as a value without quotes — {@code b: {{status}}} — which YAML reads as a
 * mapping, kept in the composed tree in its place so the loader can say what it is wherever it ends up.
 *
 * @param content what was written between the braces, trimmed; never {@code null}, {@code ""} for
 *        <code>{{}}</code>
 */
record UnquotedPlaceholder(String content) {

    /**
     * Renders the placeholder as it was written, without the quotes it needs.
     *
     * @return {@code {{content}}}
     */
    @Override
    public String toString() {
        return Placeholders.OPENING + content + Placeholders.CLOSING;
    }
}
