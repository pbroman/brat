/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.ServiceLoader;

import dev.pbroman.brat.core.api.interpolation.BratFunction;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.runner.Brat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

class PluginsDirectoryTest {

    @TempDir
    private Path temp;

    private Path directory;

    @BeforeEach
    void setUp() throws IOException {
        directory = Files.createDirectory(temp.resolve("plugins"));
    }

    @Test
    void open_findsThePluginsInTheJarsInTheOrderOfTheirNames() {
        // given - written in the opposite order
        PluginJar.function(directory.resolve("c.jar"), "Third", "third", "3");
        PluginJar.function(directory.resolve("b.jar"), "Second", "second", "2");
        PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");

        // when
        try (var underTest = PluginsDirectory.open(directory)) {
            // then
            assertThat(functionNames(underTest)).containsExactly("first", "second", "third");
        }
    }

    @Test
    void open_ignoresSubdirectoriesAndOtherFiles() throws IOException {
        // given
        PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");
        PluginJar.function(Files.createDirectory(directory.resolve("old")).resolve("b.jar"), "Old", "old", "0");
        PluginJar.function(directory.resolve("c.jar.bak"), "Backup", "backup", "0");
        Files.createDirectory(directory.resolve("d.jar"));

        // when
        try (var underTest = PluginsDirectory.open(directory)) {
            // then
            assertThat(functionNames(underTest)).containsExactly("first");
        }
    }

    @Test
    void open_letsAPluginUseAClassFromAnotherJar() {
        // given
        var library = PluginJar.of(
                directory.resolve("z-library.jar"),
                "Greeting",
                "public class Greeting { public static String text() { return \"hello\"; } }",
                List.of(),
                null);
        var source = """
                public final class Greet implements dev.pbroman.brat.core.api.interpolation.BratFunction {
                    public String name() { return "greet"; }
                    public String apply(java.util.List<String> args) { return Greeting.text(); }
                }
                """;
        PluginJar.of(directory.resolve("greet.jar"), "Greet", source, List.of(library), "Greet");

        // when
        try (var underTest = PluginsDirectory.open(directory)) {
            // then
            var greet = ServiceLoader.load(BratFunction.class, underTest.classLoader())
                    .findFirst()
                    .orElseThrow();
            assertThat(greet.apply(List.of())).isEqualTo("hello");
        }
    }

    @Test
    void open_seesWhatBratSeesWhenThereIsNoDirectory() throws ClassNotFoundException {
        // when
        try (var underTest = PluginsDirectory.open(null)) {
            // then
            assertThat(functionNames(underTest)).isEmpty();
            assertThat(underTest.classLoader().loadClass(Brat.class.getName())).isSameAs(Brat.class);
        }
    }

    @Test
    void open_prefersBratsOwnClassOverOneInAJar() throws ClassNotFoundException {
        // given - a jar bringing its own copy of a class BRAT holds
        PluginJar.of(
                directory.resolve("copy.jar"),
                "dev.pbroman.brat.cli.BratCli",
                "package dev.pbroman.brat.cli; public class BratCli {}",
                List.of(),
                null);

        // when
        try (var underTest = PluginsDirectory.open(directory)) {
            // then
            assertThat(underTest.classLoader().loadClass(BratCli.class.getName()))
                    .isSameAs(BratCli.class);
        }
    }

    @Test
    void open_throwsNamingADirectoryThatIsNotThere() {
        // given
        var missing = temp.resolve("plugnis");

        // when / then
        assertThatThrownBy(() -> PluginsDirectory.open(missing))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("plugnis");
    }

    @Test
    void open_throwsNamingAFileGivenAsTheDirectory() {
        // given
        var jar = PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");

        // when / then
        assertThatThrownBy(() -> PluginsDirectory.open(jar))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("a.jar");
    }

    @Test
    void open_throwsNamingADirectoryWithoutJars() throws IOException {
        // given
        Files.writeString(directory.resolve("README.md"), "put jars here");

        // when / then
        assertThatThrownBy(() -> PluginsDirectory.open(directory))
                .isInstanceOf(BratException.class)
                .hasMessageContaining(directory.toString());
    }

    @Test
    void open_throwsNamingADamagedJar() throws IOException {
        // given - a sound jar, and one cut off half-way, as by an interrupted download
        var sound = PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");
        var bytes = Files.readAllBytes(sound);
        Files.write(directory.resolve("b.jar"), Arrays.copyOf(bytes, bytes.length / 2));

        // when / then
        assertThatThrownBy(() -> PluginsDirectory.open(directory))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("b.jar")
                .hasMessageNotContaining("a.jar");
    }

    @Test
    void open_throwsNamingAnEmptyJarFile() throws IOException {
        // given
        Files.createFile(directory.resolve("empty.jar"));

        // when / then
        assertThatThrownBy(() -> PluginsDirectory.open(directory))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("empty.jar");
    }

    @Test
    void open_throwsNamingADirectoryThatCannotBeRead() {
        // given - a user who may read everything, such as root, cannot be refused
        PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");
        assumeThat(directory.toFile().setReadable(false)).isTrue();
        assumeThat(Files.isReadable(directory)).isFalse();

        // when / then
        try {
            assertThatThrownBy(() -> PluginsDirectory.open(directory))
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining(directory.toString());
        } finally {
            directory.toFile().setReadable(true);
        }
    }

    @Test
    void close_endsLoadingFromTheJars() {
        // given
        PluginJar.function(directory.resolve("a.jar"), "First", "first", "1");
        var underTest = PluginsDirectory.open(directory);

        // when
        underTest.close();

        // then
        assertThatThrownBy(() -> underTest.classLoader().loadClass("First")).isInstanceOf(ClassNotFoundException.class);
    }

    private static List<String> functionNames(PluginsDirectory plugins) {
        return ServiceLoader.load(BratFunction.class, plugins.classLoader()).stream()
                .map(provider -> provider.get().name())
                .toList();
    }
}
