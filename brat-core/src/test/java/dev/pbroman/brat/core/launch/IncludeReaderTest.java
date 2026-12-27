/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.launch;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.loader.SourceDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IncludeReaderTest {

    @TempDir
    Path dir;

    @TempDir
    Path classpath;

    private IncludeReader underTest;

    @BeforeEach
    void setUp() throws IOException {
        underTest = new IncludeReader(
                new URLClassLoader(new URL[] {classpath.toUri().toURL()}, null));
    }

    private static void write(Path root, String path, String content) throws IOException {
        var file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private String suite() {
        return "file:" + dir.resolve("api/users.brat.yaml");
    }

    @Test
    void read_findsAFileRelativeToTheIncludingOne() throws IOException {
        // given
        write(dir, "api/expected/user.json", "\"größe\"");

        // when / then
        assertThat(underTest.read("expected/user.json", suite()))
                .isEqualTo(new SourceDocument("\"größe\"", "file:" + dir.resolve("api") + "/expected/user.json"));
    }

    @Test
    void read_mayLeaveTheIncludingFilesDirectory() throws IOException {
        // given
        write(dir, "api/users.brat.yaml", "");
        write(dir, "shared/user.json", "1");

        // when / then
        assertThat(underTest.read("../shared/user.json", suite()).content()).isEqualTo("1");
    }

    @Test
    void read_staysOnTheClasspathForAClasspathDocument() throws IOException {
        // given
        write(classpath, "suites/templates/user.json", "1");
        write(classpath, "shared/user.json", "2");

        // when / then
        var template = "classpath:suites/templates/temp-user.brat-template.yaml";
        assertThat(underTest.read("user.json", template))
                .isEqualTo(new SourceDocument("1", "classpath:suites/templates/user.json"));
        assertThat(underTest.read("../../shared/user.json", template))
                .isEqualTo(new SourceDocument("2", "classpath:shared/user.json"));
    }

    @Test
    void read_takesAPrefixedPathAsItIs() throws IOException {
        // given
        write(dir, "elsewhere/user.json", "1");
        write(classpath, "shared/user.json", "2");

        // when / then
        assertThat(underTest
                        .read("file:" + dir.resolve("elsewhere/user.json"), null)
                        .content())
                .isEqualTo("1");
        assertThat(underTest.read("classpath:shared/user.json", suite()).content())
                .isEqualTo("2");
    }

    @Test
    void read_namesTheLocationWhereThereIsNoFile() throws IOException {
        // given
        write(dir, "api/expected/user.json", "1");

        // when / then
        assertThatThrownBy(() -> underTest.read("usr.json", suite()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("file:" + dir.resolve("api/usr.json"));
        assertThatThrownBy(() -> underTest.read("expected", suite()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("file:" + dir.resolve("api/expected"));
        assertThatThrownBy(() -> underTest.read("../../usr.json", "classpath:users.brat.yaml"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("classpath:");
    }

    @Test
    void read_rejectsARelativePathInADocumentWithoutALocation() {
        // when / then
        assertThatThrownBy(() -> underTest.read("user.json", null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("relative");
        assertThatThrownBy(() -> underTest.read("user.json", "<string>"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("relative");
    }

    @Test
    void read_throwsForANullOrBlankPath() {
        // when / then
        assertThatThrownBy(() -> underTest.read(null, suite())).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> underTest.read(" ", suite())).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForANullClassLoader() {
        // when / then
        assertThatThrownBy(() -> new IncludeReader(null)).isInstanceOf(BratException.class);
    }

    @Test
    void read_rejectsAPathTheFilesystemCannotHold() {
        // when / then
        assertThatThrownBy(() -> underTest.read("a\0b.json", suite()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("there is no file at");
    }
}
