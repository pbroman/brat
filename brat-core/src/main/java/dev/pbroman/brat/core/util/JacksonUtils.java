/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import tools.jackson.core.JacksonException;

/**
 * Utilities for JSON/YAML parsing with Jackson.
 */
public final class JacksonUtils {

    private JacksonUtils() {
        // utility class
    }

    /**
     * Returns only the location line and column of a {@link JacksonException}. This is to avoid the exception
     * message exposing potential secrets in the YAML document.
     *
     * @param e - the {@link JacksonException}
     * @return a string with the location
     */
    public static String locationOf(JacksonException e) {
        var location = e.getLocation();
        return location == null ? "" : " at line " + location.getLineNr() + ", column " + location.getColumnNr();
    }
}
