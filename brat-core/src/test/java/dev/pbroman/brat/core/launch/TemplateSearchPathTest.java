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
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.List;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.loader.TemplateDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TemplateSearchPathTest {

    private static final String TEMPLATE = """
            requests:
              - name: create user
            """;

    @TempDir
    Path dir;

    @TempDir
    Path classpath;

    // ---------- the places, in order ----------

    @Test
    void searched_listsBesideTheSuiteThenTheLaunchLocationsInOrderThenTheClasspath() throws IOException {
        // given
        var shared = Files.createDirectories(dir.resolve("shared"));
        var company = Files.createDirectories(dir.resolve("company"));

        // when
        var underTest = new TemplateSearchPath(
                "file:" + dir.resolve("api/users.brat.yaml"), List.of(shared.toString(), company.toString()), loader());

        // then
        assertThat(underTest.searched())
                .containsExactly(
                        "file:" + dir.resolve("api") + "/templates/",
                        "file:" + shared + "/",
                        "file:" + company + "/",
                        "classpath:brat/templates/");
    }

    @Test
    void searched_placesTheDirectoryBesideAClasspathSuiteOnTheClasspath() {
        // when
        var underTest = new TemplateSearchPath("classpath:suites/users.brat.yaml", List.of(), loader());

        // then
        assertThat(underTest.searched()).containsExactly("classpath:suites/templates/", "classpath:brat/templates/");
    }

    @Test
    void searched_keepsTheClasspathPrefixForASuiteAtTheClasspathRoot() {
        // when
        var underTest = new TemplateSearchPath("classpath:users.brat.yaml", List.of(), loader());

        // then
        assertThat(underTest.searched()).containsExactly("classpath:templates/", "classpath:brat/templates/");
    }

    @Test
    void find_givesATemplateBesideASuiteAtTheClasspathRootAClasspathOrigin() throws IOException {
        // given
        write(classpath, "templates/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath("classpath:users.brat.yaml", List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("classpath:templates/temp-user.brat-template.yaml");
    }

    @Test
    void searched_hasNoPlaceBesideASuiteWithNoLocation() throws IOException {
        // given
        var shared = Files.createDirectories(dir.resolve("shared"));

        // when
        var underTest = new TemplateSearchPath(null, List.of(shared.toString()), loader());

        // then
        assertThat(underTest.searched()).containsExactly("file:" + shared + "/", "classpath:brat/templates/");
    }

    @Test
    void searched_resolvesARelativeLaunchLocationAgainstTheWorkingDirectory() {
        // given - the module directory is the working directory under Maven and the IDE alike
        var expected = Path.of("src/test/resources").toAbsolutePath().normalize();

        // when
        var underTest = new TemplateSearchPath(null, List.of("src/test/resources"), loader());

        // then
        assertThat(underTest.searched().getFirst()).isEqualTo("file:" + expected + "/");
    }

    @Test
    void searched_acceptsAFilePrefixedLaunchLocation() throws IOException {
        // given
        var shared = Files.createDirectories(dir.resolve("shared"));

        // when
        var underTest = new TemplateSearchPath(null, List.of("file:" + shared), loader());

        // then
        assertThat(underTest.searched().getFirst()).isEqualTo("file:" + shared + "/");
    }

    @Test
    void searched_keepsAClasspathLaunchLocationEndingItInASlash() {
        // when
        var underTest =
                new TemplateSearchPath(null, List.of("classpath:company/templates", "classpath:other/"), loader());

        // then
        assertThat(underTest.searched())
                .containsExactly("classpath:company/templates/", "classpath:other/", "classpath:brat/templates/");
    }

    // ---------- finding a name ----------

    @Test
    void find_findsATemplateBesideTheSuiteWithItsLocationAsOrigin() throws IOException {
        // given
        var file = write(dir, "api/templates/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).contains(new TemplateDocument(TEMPLATE, "file:" + file));
    }

    @Test
    void find_findsABratTemplateYmlFile() throws IOException {
        // given
        var file = write(dir, "api/templates/temp-user.brat-template.yml", TEMPLATE);
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).contains(new TemplateDocument(TEMPLATE, "file:" + file));
    }

    @Test
    void find_findsANameWithANamespaceInItsSubdirectory() throws IOException {
        // given
        var file = write(dir, "shared/acme/problem-json.brat-template.yaml", TEMPLATE);
        var underTest =
                new TemplateSearchPath(null, List.of(dir.resolve("shared").toString()), loader());

        // when
        var result = underTest.find("acme/problem-json");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("file:" + file);
    }

    @Test
    void find_prefersTheTemplateBesideTheSuiteOverALaunchLocations() throws IOException {
        // given - a launch location adds templates; it never replaces one beside the suite
        var beside = write(dir, "api/templates/temp-user.brat-template.yaml", "requests: []\n");
        write(dir, "shared/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath(
                "file:" + dir.resolve("api/users.brat.yaml"),
                List.of(dir.resolve("shared").toString()),
                loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("file:" + beside);
    }

    @Test
    void find_prefersALaunchLocationOverTheClasspath() throws IOException {
        // given
        var shared = write(dir, "shared/temp-user.brat-template.yaml", TEMPLATE);
        write(classpath, "brat/templates/temp-user.brat-template.yaml", "requests: []\n");
        var underTest =
                new TemplateSearchPath(null, List.of(dir.resolve("shared").toString()), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("file:" + shared);
    }

    @Test
    void find_searchesTheLaunchLocationsInTheirOrder() throws IOException {
        // given
        var second = write(dir, "second/temp-user.brat-template.yaml", TEMPLATE);
        write(dir, "third/temp-user.brat-template.yaml", "requests: []\n");
        Files.createDirectories(dir.resolve("first"));
        var underTest = new TemplateSearchPath(
                null,
                List.of(
                        dir.resolve("first").toString(),
                        dir.resolve("second").toString(),
                        dir.resolve("third").toString()),
                loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("file:" + second);
    }

    @Test
    void find_findsATemplateOnTheClasspathWithTheGivenClassLoader() throws IOException {
        // given
        write(classpath, "brat/templates/acme/problem-json.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath(null, List.of(), loader());

        // when
        var result = underTest.find("acme/problem-json");

        // then
        assertThat(result)
                .contains(new TemplateDocument(
                        TEMPLATE, "classpath:brat/templates/acme/problem-json.brat-template.yaml"));
    }

    @Test
    void find_findsATemplateBesideAClasspathSuite() throws IOException {
        // given
        write(classpath, "suites/templates/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath("classpath:suites/users.brat.yaml", List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result)
                .map(TemplateDocument::origin)
                .contains("classpath:suites/templates/temp-user.brat-template.yaml");
    }

    @Test
    void find_findsATemplateInAClasspathLaunchLocation() throws IOException {
        // given
        write(classpath, "company/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath(null, List.of("classpath:company"), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("classpath:company/temp-user.brat-template.yaml");
    }

    @Test
    void find_returnsEmptyWhenNoPlaceHoldsTheName() throws IOException {
        // given
        write(dir, "api/templates/other.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).isEmpty();
    }

    @Test
    void find_returnsEmptyForAPlaceBesideTheSuiteThatDoesNotExist() {
        // given - a suite needs no templates directory
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).isEmpty();
    }

    @Test
    void find_doesNotCountADirectoryNamedLikeATemplate() throws IOException {
        // given
        Files.createDirectories(dir.resolve("api/templates/temp-user.brat-template.yaml"));
        var shared = write(dir, "shared/temp-user.brat-template.yaml", TEMPLATE);
        var underTest = new TemplateSearchPath(
                "file:" + dir.resolve("api/users.brat.yaml"),
                List.of(dir.resolve("shared").toString()),
                loader());

        // when
        var result = underTest.find("temp-user");

        // then
        assertThat(result).map(TemplateDocument::origin).contains("file:" + shared);
    }

    @Test
    void find_rejectsBothExtensionsInOnePlaceNamingBoth() throws IOException {
        // given
        var yaml = write(dir, "api/templates/temp-user.brat-template.yaml", TEMPLATE);
        var yml = write(dir, "api/templates/temp-user.brat-template.yml", TEMPLATE);
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // then
        assertThatThrownBy(() -> underTest.find("temp-user"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining(yaml.toString())
                .hasMessageContaining(yml.toString())
                .hasMessageContaining("remove one");
    }

    @Test
    void find_rejectsBothExtensionsOnTheClasspathNamingBoth() throws IOException {
        // given
        write(classpath, "brat/templates/temp-user.brat-template.yaml", TEMPLATE);
        write(classpath, "brat/templates/temp-user.brat-template.yml", TEMPLATE);
        var underTest = new TemplateSearchPath(null, List.of(), loader());

        // then
        assertThatThrownBy(() -> underTest.find("temp-user"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("classpath:brat/templates/temp-user.brat-template.yaml")
                .hasMessageContaining("classpath:brat/templates/temp-user.brat-template.yml");
    }

    @Test
    void find_throwsForAFileFoundThatCannotBeReadNamingIt() throws IOException {
        // given
        var file = write(dir, "api/templates/temp-user.brat-template.yaml", TEMPLATE);
        assumeTrue(file.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeTrue(!Files.isReadable(file), "running as a user who reads everything");
        var underTest = new TemplateSearchPath("file:" + dir.resolve("api/users.brat.yaml"), List.of(), loader());

        // then
        assertThatThrownBy(() -> underTest.find("temp-user"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining(file.toString());
    }

    // ---------- the arguments ----------

    @Test
    void constructor_rejectsAFilesystemLocationThatDoesNotExistNamingIt() {
        // given
        var missing = dir.resolve("shraed");

        // then
        assertThatThrownBy(() -> new TemplateSearchPath(null, List.of(missing.toString()), loader()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("templates directory")
                .hasMessageContaining(missing.toString())
                .hasMessageContaining("does not exist");
    }

    @Test
    void constructor_rejectsAFilesystemLocationThatIsNotADirectory() throws IOException {
        // given
        var file = write(dir, "shared.txt", "x");

        // then
        assertThatThrownBy(() -> new TemplateSearchPath(null, List.of(file.toString()), loader()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining(file.toString())
                .hasMessageContaining("is not a directory");
    }

    @Test
    void constructor_rejectsASuiteLocationWithoutAPrefix() {
        // then
        assertThatThrownBy(() -> new TemplateSearchPath("api/users.brat.yaml", List.of(), loader()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("api/users.brat.yaml");
    }

    @Test
    void constructor_throwsForNullLocationsANullOrBlankLocationOrANullClassLoader() {
        // then
        assertThatThrownBy(() -> new TemplateSearchPath(null, null, loader())).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new TemplateSearchPath(null, Arrays.asList((String) null), loader()))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new TemplateSearchPath(null, List.of(" "), loader()))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new TemplateSearchPath(null, List.of(), null)).isInstanceOf(BratException.class);
    }

    /**
     * A class loader seeing only the test's own classpath directory, so nothing on the real classpath
     * answers a lookup.
     *
     * @return the class loader
     */
    private ClassLoader loader() {
        try {
            return new URLClassLoader(new URL[] {classpath.toUri().toURL()}, null);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Writes a file, creating the directories its name holds.
     *
     * @param root the directory to write under
     * @param name the file name, possibly with directories before it
     * @param content its content
     * @return the written file
     * @throws IOException if it cannot be written
     */
    private static Path write(Path root, String name, String content) throws IOException {
        var file = root.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }
}
