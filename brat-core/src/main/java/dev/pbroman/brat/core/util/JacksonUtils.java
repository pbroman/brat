/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Utilities for JSON/YAML parsing with Jackson.
 */
public final class JacksonUtils {

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
            .build();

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

    /**
     * Escapes a key as one reference token of a JSON Pointer (RFC 6901): {@code ~} as {@code ~0}, then
     * {@code /} as {@code ~1}, so {@code a/b} is {@code a~1b} and {@code c~d} is {@code c~0d}.
     *
     * @param key the key; must not be {@code null}
     * @return the reference token, without the {@code /} that precedes it in a pointer
     */
    public static String pointerToken(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }

    /**
     * Writes a value as JSON.
     * <p>
     * A map is written as an object, its keys as text in the map's iteration order; a list as an array;
     * a {@link BigDecimal} in plain notation with its digits as they are ({@code 9.90} stays
     * {@code 9.90}, {@code 1e3} is {@code 1000}); any other number, a boolean, a string and {@code null}
     * as JSON writes them. Nothing is escaped beyond what JSON requires, so non-ASCII text stays as it is.
     * Compact output has no whitespace between tokens; pretty output puts each field and array entry on
     * its own line, indented two spaces per level.
     *
     * @param value a map, a list, a string, a number, a boolean or {@code null}, nested to any depth
     * @param pretty whether to write it pretty rather than compact
     * @return the JSON text; {@code null} is {@code "null"}
     * @throws BratException if {@code value} holds, at any depth, anything else, naming that value's type;
     *         or a map with a {@code null} key, which JSON cannot write
     */
    public static String toJson(Object value, boolean pretty) {
        requireJsonShaped(value);
        var writer = pretty
                ? JSON.writer()
                        .with(new DefaultPrettyPrinter().withArrayIndenter(DefaultIndenter.SYSTEM_LINEFEED_INSTANCE))
                : JSON.writer();
        return writer.writeValueAsString(value);
    }

    private static void requireJsonShaped(Object value) {
        switch (value) {
            case null -> {
                // JSON null
            }
            case Map<?, ?> map -> {
                for (var entry : map.entrySet()) {
                    if (entry.getKey() == null) {
                        throw new BratException("A map with a null key has no JSON form");
                    }
                    requireJsonShaped(entry.getValue());
                }
            }
            case List<?> list -> {
                for (var entry : list) {
                    requireJsonShaped(entry);
                }
            }
            case String text -> {
                // a JSON string
            }
            case Number number -> {
                // a JSON number
            }
            case Boolean bool -> {
                // a JSON boolean
            }
            default ->
                throw new BratException("A value of type " + value.getClass().getName() + " has no JSON form");
        }
    }
}
