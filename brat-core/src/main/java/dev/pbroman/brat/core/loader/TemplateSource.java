/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.util.List;
import java.util.Optional;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.Constants;

/**
 * Finds a template by the name a suite calls it by.
 * <p>
 * <strong>A name, not a path</strong>: a template is shared, and the suite calling it need not say where it
 * lives. A source may look in several places, and a name means one template throughout a load, wherever it is
 * written. A file one document means exactly is read by an {@link IncludeSource}, by its path.
 * <p>
 * The loader takes content, not files, so where templates come from is the caller's to say. A run gets its
 * source from the launch, which searches beside the suite, the locations named at launch and the classpath;
 * an editor holding documents in memory passes its own.
 * <p>
 * <strong>The names a source is asked for.</strong> The loader checks a name where the suite writes it and
 * only ever asks for a valid one: one or more segments separated by {@code /}, none of them empty,
 * {@code .} or {@code ..}, the name holding no {@code \} and no {@code :}, and not ending in
 * one of the template file endings,
 * {@link Constants#TEMPLATE_EXTENSIONS}. A segment is otherwise unrestricted. Whether
 * {@code Temp-User} and {@code temp-user} name one template is the source's medium's answer, and left
 * undefined here.
 */
@FunctionalInterface
public interface TemplateSource {

    /** A source holding no templates: what a document loaded without one is given. */
    TemplateSource NONE = name -> Optional.empty();

    /**
     * Finds the template called {@code name}.
     * <p>
     * Called at most once per name per load: the loader keeps what was found for the rest of that load.
     *
     * @param name the template's name as the suite writes it, valid as the type's documentation says; never
     *        {@code null}
     * @return the template's content and origin, or empty if this source holds no template of that name
     * @throws BratException if a template of that name exists and cannot be read, or the name is ambiguous
     *         within this source — naming what was found. A source never throws for a template it simply
     *         does not hold
     */
    Optional<SourceDocument> find(String name);

    /**
     * Where this source looks, in the order it looks, for an error saying a template was not found.
     *
     * @return each place as an author would recognise it, such as {@code file:/work/api/templates/}; never
     *         {@code null}, and empty by default, when the error lists nothing
     */
    default List<String> searched() {
        return List.of();
    }
}
