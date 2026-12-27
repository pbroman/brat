/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Require;

/**
 * A document a {@link TemplateSource} or an {@link IncludeSource} hands the loader: its text, with what to call
 * it in an error.
 *
 * @param content the document's text; never {@code null}
 * @param origin what to call the document in an error and in the positions of the values it gives — its
 *        location, such as {@code file:/work/api/templates/temp-user.brat-template.yaml}; never {@code null}
 *        or blank
 */
public record SourceDocument(String content, String origin) {

    /**
     * Checks the components.
     *
     * @param content the document's text; must not be {@code null}
     * @param origin what to call the document in an error; must not be {@code null} or blank
     * @throws BratException if {@code content} is {@code null}, or {@code origin} is {@code null} or blank
     */
    public SourceDocument {
        Require.nonNull(content, "A source document's content must not be null");
        Require.nonBlank(origin, "A source document's origin must not be blank");
    }
}
