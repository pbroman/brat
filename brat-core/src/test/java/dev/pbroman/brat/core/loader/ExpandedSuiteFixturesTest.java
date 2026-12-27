/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.launch.IncludeReader;
import dev.pbroman.brat.core.launch.TemplateSearchPath;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static dev.pbroman.brat.core.loader.TreeAssertions.assertSameTree;
import static dev.pbroman.brat.core.util.Constants.FILE_PREFIX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Every suite file in the repository, expanded and printed, reads back as its expansion and expands to the same
 * tree; and, where the suite itself loads, the printed text loads with no templates. A suite broken on purpose
 * so that it does not expand is listed, and must fail to.
 */
class ExpandedSuiteFixturesTest {

    private static final IncludeReader INCLUDES = new IncludeReader(ExpandedSuiteFixturesTest.class.getClassLoader());

    /** Suites whose templates are found only through a directory given at launch, by path from the root. */
    private static final Map<String, String> LAUNCH_TEMPLATES = Map.of(
            "brat-cli/src/test/resources/cli/templated/templated.brat.yaml",
            "brat-cli/src/test/resources/cli/shared-templates");

    /** Suites broken on purpose so that they do not expand, by path from the root. */
    private static final Set<String> DOES_NOT_EXPAND =
            Set.of("brat-integration-tests/src/test/resources/suites/broken/templated/undeclared-arg.brat.yaml");

    static Stream<String> suiteFiles() throws IOException {
        return SuiteSchemaFixturesTest.suiteFiles().filter(path -> !DOES_NOT_EXPAND.contains(path));
    }

    static Stream<String> suiteFilesThatDoNotExpand() {
        return DOES_NOT_EXPAND.stream().sorted();
    }

    @ParameterizedTest
    @MethodSource("suiteFilesThatDoNotExpand")
    void suiteFile_listedAsNotExpandingFailsToExpand(String relativePath) {
        // when
        var expanding = assertThatCode(() -> expanded(relativePath));

        // then - and it exists, so the listing is not stale
        assertThat(root().resolve(relativePath)).isRegularFile();
        expanding.isInstanceOf(BratException.class);
    }

    @ParameterizedTest
    @MethodSource("suiteFiles")
    void suiteFile_printsYamlThatReadsBackAsItsExpansion(String relativePath) throws IOException {
        // given
        var document = expanded(relativePath);

        // when
        var printed = ExpandedSuitePrinter.print(document, location(relativePath));

        // then
        assertSameTree(YamlComposer.compose(printed, YamlLimits.SUITE).root(), document.root());
    }

    @ParameterizedTest
    @MethodSource("suiteFiles")
    void suiteFile_printedLoadsWithoutTemplatesAndExpandsToTheSameTree(String relativePath) throws IOException {
        // given
        var document = expanded(relativePath);
        var printed = ExpandedSuitePrinter.print(document, location(relativePath));

        // when
        var again = SuiteExpander.expand(
                printed, "<printed>", TemplateSource.NONE, IncludeSource.NONE, Set.of("http"), warning -> {});

        // then
        assertSameTree(again.root(), document.root());
        if (loads(relativePath)) {
            assertThatCode(() -> SuiteLoader.httpOnly().load(printed, "<printed>", TemplateSource.NONE))
                    .as(relativePath)
                    .doesNotThrowAnyException();
        }
    }

    /**
     * The suite file at {@code relativePath}, expanded with its templates as a launch would find them.
     *
     * @param relativePath the file's path from the repository root
     * @return its expansion
     * @throws IOException if it cannot be read
     */
    private static YamlDocument expanded(String relativePath) throws IOException {
        return SuiteExpander.expand(
                read(relativePath),
                location(relativePath),
                templatesOf(relativePath),
                INCLUDES,
                Set.of("http"),
                warning -> {});
    }

    /**
     * Whether the suite file at {@code relativePath} loads, with its templates, on a loader that knows HTTP
     * alone: not one broken on purpose, nor one needing a plugin's protocol or auth type.
     *
     * @param relativePath the file's path from the repository root
     * @return whether it loads
     * @throws IOException if it cannot be read
     */
    private static boolean loads(String relativePath) throws IOException {
        var yaml = read(relativePath);
        try {
            SuiteLoader.httpOnly().load(yaml, location(relativePath), templatesOf(relativePath), INCLUDES);
            return true;
        } catch (BratException e) {
            return false;
        }
    }

    private static String read(String relativePath) throws IOException {
        return Files.readString(root().resolve(relativePath), StandardCharsets.UTF_8);
    }

    private static TemplateSearchPath templatesOf(String relativePath) {
        var extra = LAUNCH_TEMPLATES.containsKey(relativePath)
                ? List.of(root().resolve(LAUNCH_TEMPLATES.get(relativePath)).toString())
                : List.<String>of();
        return new TemplateSearchPath(location(relativePath), extra, ExpandedSuiteFixturesTest.class.getClassLoader());
    }

    private static String location(String relativePath) {
        return FILE_PREFIX + root().resolve(relativePath).toAbsolutePath();
    }

    private static Path root() {
        return Path.of(System.getProperty("brat.repository.root"));
    }
}
