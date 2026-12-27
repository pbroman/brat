/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.util;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void readFileToString_resolvesFilePrefixAgainstFilesystem() throws IOException {
        // given
        var file = tempDir.resolve("greeting.txt");
        Files.writeString(file, "hello from filesystem");

        // when
        var content = ResourceReader.readFileToString("file:" + file);

        // then
        assertThat(content).isEqualTo("hello from filesystem");
    }

    @Test
    void readFileToString_resolvesClasspathPrefixAgainstClassloader() {
        // when
        var content = ResourceReader.readFileToString("classpath:resource-reader/greeting.txt");

        // then
        assertThat(content).isEqualTo("hello from classpath");
    }

    @Test
    void readFileToString_resolvesBarePathAgainstClassloader() {
        // when
        var content = ResourceReader.readFileToString("resource-reader/greeting.txt");

        // then
        assertThat(content).isEqualTo("hello from classpath");
    }

    @Test
    void readFileToString_defaultsToUtf8() {
        // when
        var content = ResourceReader.readFileToString("resource-reader/greeting-utf8.txt");

        // then
        assertThat(content).isEqualTo("café");
    }

    @Test
    void readFileToString_appliesGivenCharset() {
        // when
        var content =
                ResourceReader.readFileToString("resource-reader/greeting-latin1.txt", StandardCharsets.ISO_8859_1);

        // then
        assertThat(content).isEqualTo("café");
    }

    @Test
    void readFileToString_throwsBratExceptionWhenFileMissing() {
        // given
        var missingFile = tempDir.resolve("does-not-exist.txt");

        // then
        assertThatThrownBy(() -> ResourceReader.readFileToString("file:" + missingFile))
                .isInstanceOf(BratException.class);
    }

    @Test
    void readFileToString_throwsBratExceptionWhenClasspathResourceMissing() {
        // then
        assertThatThrownBy(() -> ResourceReader.readFileToString("classpath:resource-reader/does-not-exist.txt"))
                .isInstanceOf(BratException.class);
    }

    @Test
    void readFileToString_throwsForADirectory() {
        // then - a directory opens as a stream of zero bytes rather than failing, so reading one
        // would put an empty body on the wire instead of naming the mistake. All three media
        assertThatThrownBy(() -> ResourceReader.readFileToString("file:" + tempDir))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ResourceReader.readFileToString("classpath:resource-reader"))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ResourceReader.readFileToString("org/junit/jupiter/api"))
                .isInstanceOf(BratException.class);
    }

    @Test
    void readFileToString_throwsBratExceptionForUnsupportedScheme() {
        // then
        assertThatThrownBy(() -> ResourceReader.readFileToString("http://example.com/greeting.txt"))
                .isInstanceOf(BratException.class);
    }

    // --- resolve ---

    @Test
    void resolve_returnsAPrefixedLocationUnchanged() {
        // then - a prefix makes a location absolute in its own medium, whatever the suite's is
        assertThat(ResourceReader.resolve("file:/srv/bodies/order.json", "file:/elsewhere/suite.yaml"))
                .isEqualTo("file:/srv/bodies/order.json");
        assertThat(ResourceReader.resolve("classpath:bodies/order.json", "file:/srv/suite.yaml"))
                .isEqualTo("classpath:bodies/order.json");
    }

    @Test
    void resolve_resolvesABarePathAgainstTheSuitesDirectory() {
        // when
        var resolved = ResourceReader.resolve("bodies/order.json", "file:/srv/suites/orders.yaml");

        // then
        assertThat(resolved).isEqualTo("file:/srv/suites/bodies/order.json");
    }

    @Test
    void resolve_keepsTheSuitesMediumForABarePath() {
        // then - a suite loaded from the classpath resolves its bodies there too, and a bare suite
        // location stays bare, which ResourceReader reads as a classpath lookup
        assertThat(ResourceReader.resolve("bodies/order.json", "classpath:suites/orders.yaml"))
                .isEqualTo("classpath:suites/bodies/order.json");
        assertThat(ResourceReader.resolve("bodies/order.json", "suites/orders.yaml"))
                .isEqualTo("suites/bodies/order.json");
    }

    @Test
    void resolve_returnsTheLocationWhenABareSuiteNamesNoDirectory() {
        // when - a bare suite location with no '/' is its own directory, and has no prefix to keep
        var resolved = ResourceReader.resolve("bodies/order.json", "orders.yaml");

        // then
        assertThat(resolved).isEqualTo("bodies/order.json");
    }

    @Test
    void resolve_keepsTheSuitesPrefixWhenItNamesNoDirectory() {
        // then - a suite in the working directory still says which medium its bodies live in, so the
        // result is not a bare path that the classloader would then be asked for
        assertThat(ResourceReader.resolve("order.json", "file:orders.yaml")).isEqualTo("file:order.json");
        assertThat(ResourceReader.resolve("bodies/order.json", "classpath:orders.yaml"))
                .isEqualTo("classpath:bodies/order.json");
    }

    @Test
    void resolve_treatsALeadingSlashAsRelative() {
        // then - there is no bare spelling for an absolute path; 'file:' is how one is written
        assertThat(ResourceReader.resolve("/etc/passwd", "file:/srv/suites/orders.yaml"))
                .isEqualTo("file:/srv/suites//etc/passwd");
    }

    @Test
    void resolve_throwsWhenABarePathHasNoSuiteLocation() {
        // then - nothing to resolve against, and guessing a working directory would be worse
        assertThatThrownBy(() -> ResourceReader.resolve("bodies/order.json", null))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("bodies/order.json");
    }

    @Test
    void resolve_throwsWhenTheLocationIsBlank() {
        assertThatThrownBy(() -> ResourceReader.resolve("  ", "file:/srv/suite.yaml"))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ResourceReader.resolve(null, "file:/srv/suite.yaml"))
                .isInstanceOf(BratException.class);
    }

    // --- exists ---

    @Test
    void exists_isTrueForAResourceThatIsThere() throws IOException {
        // given
        var file = tempDir.resolve("present.txt");
        Files.writeString(file, "here");

        // then
        assertThat(ResourceReader.exists("file:" + file)).isTrue();
        assertThat(ResourceReader.exists("classpath:resource-reader/greeting.txt"))
                .isTrue();
        assertThat(ResourceReader.exists("resource-reader/greeting.txt")).isTrue();
    }

    @Test
    void exists_isFalseForAMissingResource() {
        // then
        assertThat(ResourceReader.exists("file:" + tempDir.resolve("absent.txt")))
                .isFalse();
        assertThat(ResourceReader.exists("classpath:resource-reader/absent.txt"))
                .isFalse();
    }

    @Test
    void exists_isTrueForAnEmptyFile() throws IOException {
        // given - an empty body file is legal, and existence must not be decided by reading
        var file = tempDir.resolve("empty.txt");
        Files.createFile(file);

        // then
        assertThat(ResourceReader.exists("file:" + file)).isTrue();
    }

    @Test
    void exists_isFalseForADirectory() {
        // then - a directory exists but cannot be read as content, which is what the caller means.
        // Both media need saying: a classpath directory yields a stream of its own listing.
        assertThat(ResourceReader.exists("file:" + tempDir)).isFalse();
        assertThat(ResourceReader.exists("classpath:resource-reader")).isFalse();
        assertThat(ResourceReader.exists("resource-reader")).isFalse();
    }

    @Test
    void exists_isTrueForAResourceInsideAJar() {
        // then - a dependency jar on the test classpath is the only way to reach the branch that runs
        // whenever BRAT itself is packaged as one
        assertThat(ResourceReader.exists("org/junit/jupiter/api/Test.class")).isTrue();
    }

    @Test
    void exists_isFalseForADirectoryInsideAJar() {
        // then - a classloader answers a directory lookup written without a trailing slash with a URL
        // carrying none either, so the jar's own entry has to decide it. Read as content it would
        // yield zero bytes, which is an empty body rather than a missing file
        assertThat(ResourceReader.exists("org/junit/jupiter/api")).isFalse();
        assertThat(ResourceReader.exists("org/junit/jupiter/api/")).isFalse();
    }

    @Test
    void exists_throwsWhenTheLocationIsBlank() {
        assertThatThrownBy(() -> ResourceReader.exists(" ")).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ResourceReader.exists(null)).isInstanceOf(BratException.class);
    }

    // ---------- a given class loader ----------

    @Test
    void readFileToString_readsAClasspathResourceOnlyTheGivenClassLoaderSees() throws IOException {
        // given
        Files.writeString(Files.createDirectories(tempDir.resolve("only-here")).resolve("greeting.txt"), "hello");

        // when
        var content = ResourceReader.readFileToString("classpath:only-here/greeting.txt", isolatedLoader());

        // then
        assertThat(content).isEqualTo("hello");
    }

    @Test
    void readFileToString_doesNotFindAResourceOnlyItsOwnClassLoaderSees() throws IOException {
        // given
        var loader = isolatedLoader();

        // then - on the test classpath, not in the given loader
        assertThatThrownBy(() -> ResourceReader.readFileToString("resource-reader/greeting-utf8.txt", loader))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("resource-reader/greeting-utf8.txt");
    }

    @Test
    void readFileToString_withAClassLoaderAppliesTheGivenCharset() {
        // when
        var content = ResourceReader.readFileToString(
                "resource-reader/greeting-latin1.txt",
                StandardCharsets.ISO_8859_1,
                getClass().getClassLoader());

        // then
        assertThat(content).isEqualTo("café");
    }

    @Test
    void readFileToString_withAClassLoaderDefaultsToUtf8() {
        // when
        var content = ResourceReader.readFileToString(
                "resource-reader/greeting-utf8.txt", getClass().getClassLoader());

        // then
        assertThat(content).isEqualTo("café");
    }

    @Test
    void readFileToString_withAClassLoaderReadsAFileLocationFromTheFilesystem() throws IOException {
        // given
        var file = Files.writeString(tempDir.resolve("greeting.txt"), "hello from filesystem");

        // when
        var content = ResourceReader.readFileToString("file:" + file, isolatedLoader());

        // then
        assertThat(content).isEqualTo("hello from filesystem");
    }

    @Test
    void readFileToString_throwsForANullClassLoader() {
        // then
        assertThatThrownBy(
                        () -> ResourceReader.readFileToString("resource-reader/greeting-utf8.txt", (ClassLoader) null))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> ResourceReader.readFileToString(
                        "resource-reader/greeting-utf8.txt", StandardCharsets.UTF_8, null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void exists_isTrueForAResourceOnlyTheGivenClassLoaderSees() throws IOException {
        // given
        Files.writeString(Files.createDirectories(tempDir.resolve("only-here")).resolve("greeting.txt"), "hello");

        // when / then
        assertThat(ResourceReader.exists("classpath:only-here/greeting.txt", isolatedLoader()))
                .isTrue();
        assertThat(ResourceReader.exists("classpath:only-here/greeting.txt")).isFalse();
    }

    @Test
    void exists_isFalseForAResourceOnlyItsOwnClassLoaderSees() throws IOException {
        // when / then
        assertThat(ResourceReader.exists("resource-reader/greeting-utf8.txt", isolatedLoader()))
                .isFalse();
    }

    @Test
    void exists_withAClassLoaderIsFalseForADirectory() throws IOException {
        // given
        Files.createDirectories(tempDir.resolve("only-here/nested"));

        // when / then
        assertThat(ResourceReader.exists("classpath:only-here/nested", isolatedLoader()))
                .isFalse();
    }

    @Test
    void exists_withAClassLoaderLooksAFileLocationUpOnTheFilesystem() throws IOException {
        // given
        var file = Files.writeString(tempDir.resolve("greeting.txt"), "hello");

        // when / then
        assertThat(ResourceReader.exists("file:" + file, isolatedLoader())).isTrue();
    }

    @Test
    void exists_throwsForANullClassLoader() {
        // then
        assertThatThrownBy(() -> ResourceReader.exists("resource-reader/greeting-utf8.txt", null))
                .isInstanceOf(BratException.class);
    }

    /**
     * A class loader seeing only the test's temporary directory, so nothing on the test classpath answers a
     * lookup through it.
     *
     * @return the class loader
     * @throws IOException if the directory cannot be turned into a URL
     */
    private ClassLoader isolatedLoader() throws IOException {
        return new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, null);
    }

    // --- resolve: dot segments ---

    @Test
    void resolve_takesDotSegmentsOutOnTheClasspath() {
        // when / then
        assertThat(ResourceReader.resolve("../shared/./user.json", "classpath:suites/users.yaml"))
                .isEqualTo("classpath:shared/user.json");
        assertThat(ResourceReader.resolve("../shared/user.json", "suites/users.yaml"))
                .isEqualTo("shared/user.json");
        assertThat(ResourceReader.resolve("classpath:a/../user.json", null)).isEqualTo("classpath:user.json");
        assertThat(ResourceReader.resolve("../templates/", "classpath:suites/users.yaml"))
                .isEqualTo("classpath:templates/");
    }

    @Test
    void resolve_keepsAParentSegmentThatLeavesTheClasspath() {
        // when / then
        assertThat(ResourceReader.resolve("../../user.json", "classpath:suites/users.yaml"))
                .isEqualTo("classpath:../user.json");
    }

    @Test
    void resolve_leavesDotSegmentsToTheFilesystem() {
        // when / then
        assertThat(ResourceReader.resolve("../shared/user.json", "file:/srv/suites/users.yaml"))
                .isEqualTo("file:/srv/suites/../shared/user.json");
    }
}
