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
 * Reads the files a suite or a template includes with {@code !include}.
 * <p>
 * <strong>A path, not a name</strong>: an included file is a part of the document that includes it, kept in a
 * file of its own. A path leads to one place, seen from that document, so the same path written in two documents
 * may be two files, and a file not there is an error here, where the place is known. What is shared and found by
 * name, whichever document asks, is a template: a {@link TemplateSource} finds those.
 * <p>
 * The loader takes content, not files, so how an included path is found is the caller's to say, as it is for
 * a {@link TemplateSource}. A run reads from the filesystem and the classpath; an editor holding documents in
 * memory passes its own.
 */
@FunctionalInterface
public interface IncludeSource {

    /** A source that reads nothing: what a document loaded without one is given. Every read throws. */
    IncludeSource NONE = (path, includedFrom) -> {
        throw new BratException("this document was loaded without a source of included files");
    };

    /**
     * Reads the file at {@code path}, as written in the document at {@code includedFrom}.
     * <p>
     * Called once for each {@code !include}, so a file included twice is asked for twice.
     *
     * @param path the path as the author wrote it; never {@code null} or blank, and holding no <code>${</code>
     *        and no <code>{{</code>
     * @param includedFrom the location of the suite or template the {@code !include} is written in, or
     *        {@code null} for a document with no location
     * @return the file's content and origin; never {@code null}
     * @throws BratException if there is no such file or it cannot be read, with a message saying where it was
     *         looked for. The loader adds the path and where the {@code !include} sits
     */
    SourceDocument read(String path, String includedFrom);
}
