/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.launch;

import java.nio.file.InvalidPathException;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.loader.IncludeSource;
import dev.pbroman.brat.core.loader.SourceDocument;
import dev.pbroman.brat.core.util.Require;
import dev.pbroman.brat.core.util.ResourceReader;

import static dev.pbroman.brat.core.util.Constants.CLASSPATH_PREFIX;
import static dev.pbroman.brat.core.util.Constants.FILE_PREFIX;

/**
 * Reads the files a launched suite and its templates include, from the filesystem and the classpath.
 * <p>
 * A path is relative to the document it is written in, in that document's medium: beside a template in a jar,
 * the file is in the jar. One starting with {@code file:} or {@code classpath:} is taken as it is.
 */
public final class IncludeReader implements IncludeSource {

    private final ClassLoader classLoader;

    /**
     * Constructs a reader.
     *
     * @param classLoader the class loader classpath locations are looked up with; must not be {@code null}
     * @throws BratException if {@code classLoader} is {@code null}
     */
    public IncludeReader(ClassLoader classLoader) {
        Require.nonNull(classLoader, "The class loader included files are found with must not be null");
        this.classLoader = classLoader;
    }

    /**
     * Reads the file at {@code path} as UTF-8.
     * <p>
     * The location is what {@link ResourceReader#resolve} makes of the two, so a path may leave the including
     * document's directory ({@code ../shared/user.json}), on the classpath too. A path starting with {@code /} is
     * relative as well: {@code file:} is how an absolute one is written.
     *
     * @param path the path as the author wrote it
     * @param includedFrom the location of the including document, {@code file:}- or {@code classpath:}-prefixed,
     *        or {@code null}
     * @return the content, its origin the location it was read from, prefixed
     * @throws BratException if {@code path} is {@code null} or blank; if it is relative and
     *         {@code includedFrom} is {@code null} or has neither prefix, saying there is nothing it could be
     *         relative to; or if there is no file at the location, it is a directory or it cannot be read,
     *         naming the location
     */
    @Override
    public SourceDocument read(String path, String includedFrom) {
        Require.nonBlank(path, "The path of an included file must not be blank");
        if (!isPrefixed(path) && (includedFrom == null || !isPrefixed(includedFrom))) {
            throw new BratException(
                    "the path is relative, and the document including it has no location for it to be relative to");
        }
        var location = ResourceReader.resolve(path, includedFrom);
        if (!exists(location)) {
            throw new BratException("there is no file at " + location);
        }
        return new SourceDocument(ResourceReader.readFileToString(location, classLoader), location);
    }

    /** Whether a file is at {@code location}; not, if it is no path the filesystem can hold. */
    private boolean exists(String location) {
        try {
            return ResourceReader.exists(location, classLoader);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static boolean isPrefixed(String location) {
        return location.startsWith(FILE_PREFIX) || location.startsWith(CLASSPATH_PREFIX);
    }
}
