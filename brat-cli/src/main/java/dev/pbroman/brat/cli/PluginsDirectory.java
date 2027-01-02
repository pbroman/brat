/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.jar.JarFile;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.runner.Brat;

/**
 * The plugin jars given to a command with {@code --plugins-dir}, and the classloader that sees them.
 * <p>
 * The classloader has BRAT's own as its parent and asks it first: a plugin is compiled against the same
 * {@code api.*} types the command runs with, and a library BRAT holds itself is BRAT's version, whatever a
 * jar in the directory brings. All jars share the one classloader, so a plugin's dependencies can be jars
 * beside it.
 * <p>
 * Close it after the runner that discovered its plugins, which may still load classes while closing.
 */
final class PluginsDirectory implements AutoCloseable {

    private static final String JAR_SUFFIX = ".jar";

    private final URLClassLoader classLoader;

    private PluginsDirectory(URL[] jars) {
        this.classLoader = new URLClassLoader(jars, Brat.class.getClassLoader());
    }

    /**
     * Opens the jars of a directory: every file directly in it whose name ends in {@code .jar}, in the order
     * of their names. Anything else in it, subdirectories included, is ignored.
     * <p>
     * Each jar is checked to be readable, and no plugin is loaded until something is looked up through
     * {@link #classLoader()}.
     *
     * @param directory the directory, relative to the working directory or absolute; {@code null} for none,
     *        which gives a classloader that sees exactly what BRAT's own does
     * @return the opened directory, to be closed by the caller
     * @throws BratException naming {@code directory}, if it does not exist, is not a directory, cannot be
     *         read, or holds no jar; or naming the jar, if one cannot be read as a jar, such as a damaged or
     *         an empty file
     */
    static PluginsDirectory open(Path directory) {
        return new PluginsDirectory(directory == null ? new URL[0] : jarsIn(directory));
    }

    private static URL[] jarsIn(Path directory) {
        if (!Files.isDirectory(directory)) {
            var problem = Files.exists(directory) ? "is not a directory" : "does not exist";
            throw new BratException("The plugins directory '" + directory + "' " + problem);
        }
        var jars = new ArrayList<Path>();
        try (var files = Files.newDirectoryStream(directory, PluginsDirectory::isJar)) {
            for (var file : files) {
                jars.add(file);
            }
        } catch (IOException | DirectoryIteratorException e) {
            throw new BratException(
                    "The plugins directory '" + directory + "' could not be read: " + e.getMessage(), e);
        }
        if (jars.isEmpty()) {
            throw new BratException("The plugins directory '" + directory + "' holds no " + JAR_SUFFIX + " file");
        }
        // The file system lists them in any order, and the order decides which of two same-named plugins wins.
        jars.sort(Comparator.naturalOrder());
        var urls = new URL[jars.size()];
        for (int i = 0; i < urls.length; i++) {
            requireReadable(jars.get(i));
            urls[i] = urlOf(jars.get(i));
        }
        return urls;
    }

    private static boolean isJar(Path file) {
        return file.toString().endsWith(JAR_SUFFIX) && Files.isRegularFile(file);
    }

    private static void requireReadable(Path jar) {
        // A classloader skips a file it cannot open as a jar, and its plugins would be missing without a word.
        try {
            new JarFile(jar.toFile()).close();
        } catch (IOException e) {
            throw new BratException("The plugin jar '" + jar + "' could not be read: " + e.getMessage(), e);
        }
    }

    private static URL urlOf(Path jar) {
        try {
            return jar.toUri().toURL();
        } catch (MalformedURLException e) {
            throw new BratException("The plugin jar '" + jar + "' has no usable URL", e);
        }
    }

    /**
     * Returns the classloader to discover plugins through.
     *
     * @return the classloader; never {@code null}
     */
    ClassLoader classLoader() {
        return classLoader;
    }

    /**
     * Closes the jars; a class not yet loaded from them can no longer be. A failure to close is ignored, since it
     * says nothing about the run and the command ends right after.
     */
    @Override
    public void close() {
        try {
            classLoader.close();
        } catch (IOException ignored) {
            // The process ends right after, which releases the files.
        }
    }
}
