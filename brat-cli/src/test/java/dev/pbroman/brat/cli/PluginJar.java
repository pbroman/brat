/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.tools.ToolProvider;

import dev.pbroman.brat.core.api.interpolation.BratFunction;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writes plugin jars for a test. The plugins are compiled while the test runs, so that no class of theirs is on
 * the test classpath, where it would be found without the jar.
 */
final class PluginJar {

    private PluginJar() {
        // no instances
    }

    /** A jar declaring one function, {@code className}, that answers {@code result} whatever its arguments. */
    static Path function(Path jar, String className, String name, String result) {
        var source = """
                public final class %s implements dev.pbroman.brat.core.api.interpolation.BratFunction {
                    public String name() { return "%s"; }
                    public String apply(java.util.List<String> args) { return "%s"; }
                }
                """.formatted(className, name, result);
        return of(jar, className, source, List.of(), className);
    }

    /** A jar declaring a function whose class is not in it. */
    static Path broken(Path jar, String declared) {
        return write(jar, null, null, declared);
    }

    /**
     * A jar of one class, compiled against the test classpath and {@code dependencies}, declaring the function
     * {@code declared}, or nothing when that is {@code null}.
     */
    static Path of(Path jar, String className, String source, List<Path> dependencies, String declared) {
        try {
            var work = Files.createDirectory(Path.of(jar + ".classes"));
            var file = Files.writeString(
                    work.resolve(className.substring(className.lastIndexOf('.') + 1) + ".java"), source);
            var classpath = new StringBuilder(System.getProperty("java.class.path"));
            for (var dependency : dependencies) {
                classpath.append(File.pathSeparator).append(dependency);
            }
            var compiler = ToolProvider.getSystemJavaCompiler();
            var messages = new StringWriter();
            var options = List.of("-proc:none", "-cp", classpath.toString(), "-d", work.toString());
            var units = compiler.getStandardFileManager(null, null, UTF_8).getJavaFileObjects(file);
            var compiled =
                    compiler.getTask(messages, null, null, options, null, units).call();
            assertThat(compiled).as(messages.toString()).isTrue();
            return write(jar, work, className.replace('.', '/') + ".class", declared);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path write(Path jar, Path classes, String classFile, String declared) {
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            if (classFile != null) {
                out.putNextEntry(new JarEntry(classFile));
                out.write(Files.readAllBytes(classes.resolve(classFile)));
                out.closeEntry();
            }
            if (declared != null) {
                out.putNextEntry(new JarEntry("META-INF/services/" + BratFunction.class.getName()));
                out.write(declared.getBytes(UTF_8));
                out.closeEntry();
            }
            return jar;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
