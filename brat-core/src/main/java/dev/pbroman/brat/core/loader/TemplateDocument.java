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
 * A template's content as a {@link TemplateSource} found it, with what to call it in an error.
 *
 * @param content the template document's text; never {@code null}
 * @param origin what to call the template in an error and in the positions of the values it gives — its
 *        location, such as {@code file:/work/api/templates/temp-user.brat-template.yaml}; never {@code null}
 *        or blank
 */
public record TemplateDocument(String content, String origin) {

    /**
     * Checks the components.
     *
     * @param content the template document's text; must not be {@code null}
     * @param origin what to call the template in an error; must not be {@code null} or blank
     * @throws BratException if {@code content} is {@code null}, or {@code origin} is {@code null} or blank
     */
    public TemplateDocument {
        Require.nonNull(content, "A template's content must not be null");
        Require.nonBlank(origin, "A template's origin must not be blank");
    }
}
