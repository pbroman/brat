/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import dev.pbroman.brat.core.exception.BratException;

/**
 * Builds the loader's errors, so that every one of them reads the same and obeys the same rule.
 * <p>
 * <strong>An error names the key and where it sat, and never echoes the value.</strong> A suite file
 * may hold a literal credential and a body file more so, and an error message travels into logs and
 * CI output: the key is what an author needs, the value is what leaks. Shared by binding and by
 * {@link SuiteChecks} because both must obey it — a second copy is a second chance to forget.
 */
final class LoaderErrors {

    private LoaderErrors() {
        // utility class
    }

    /**
     * Builds an error naming the document, the problem and where it sat.
     * <p>
     * The document named is the one the value sits in: a value from a template names the template, then
     * where it was used — {@code <template>: <message> at line 9, column 5, used at <suite> line 4, column 5}.
     * Where nothing is indexed at {@code pointer}, the error names {@code origin} and no position.
     *
     * @param origin what to call the document being loaded, or {@code null} for content with no name
     * @param document the converted document, for its position index
     * @param pointer the JSON Pointer of the offending value
     * @param message what is wrong, naming keys but never values
     * @return the exception to throw
     */
    static BratException at(String origin, YamlDocument document, String pointer, String message) {
        return new BratException(placed(origin, document, pointer, message));
    }

    /**
     * Places a message as {@link #at} does, for a warning rather than an error.
     *
     * @param origin what to call the document being loaded, or {@code null} for content with no name
     * @param document the converted document, for its position index
     * @param pointer the JSON Pointer of the value the message is about
     * @param message what to say, naming keys but never values
     * @return the message, led by the document and followed by the position
     */
    static String placed(String origin, YamlDocument document, String pointer, String message) {
        var position = document.positions().at(pointer);
        var lead = position.map(found -> found.fileOr(origin)).orElse(origin);
        var where = position.map(found -> " at " + found.render(origin, lead)).orElse("");
        var named = lead == null ? "" : lead + ": ";
        return named + message + where;
    }

    /**
     * Builds the error for a placeholder left in a document that is not a template.
     *
     * @param origin what to call the document, or {@code null} for content with no name
     * @param document the document, for its position index
     * @param pointer the JSON Pointer of the placeholder
     * @param placeholder the placeholder as written
     * @return the exception to throw
     */
    static BratException notATemplate(String origin, YamlDocument document, String pointer, String placeholder) {
        return at(
                origin,
                document,
                pointer,
                "'" + placeholder + "' is a template placeholder, and this file is not a template");
    }

    /**
     * Builds the error for a {@code !remove} that no merge found a key to delete for.
     *
     * @param origin what to call the document, or {@code null} for content with no name
     * @param document the document, for its position index
     * @param pointer the JSON Pointer of the marker
     * @return the exception to throw
     */
    static BratException nothingToRemove(String origin, YamlDocument document, String pointer) {
        return at(
                origin,
                document,
                pointer,
                "'" + RemoveMarker.TAG + "' found nothing to remove. It deletes a key that would otherwise be"
                        + " inherited from a template or from defaults");
    }
}
