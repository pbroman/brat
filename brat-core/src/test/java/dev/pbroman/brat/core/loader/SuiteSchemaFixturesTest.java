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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import dev.pbroman.brat.core.schema.SuiteSchema;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every suite file in a module's sources, checked against the committed schema as the loader composes it
 * — so anchors and merge keys resolve exactly as they do when the suite is loaded.
 * <p>
 * A file is expected to validate unless it is listed in {@link #EXPECTED_TO_FAIL}, with the location
 * its error must point at. A fixture added to any module is covered without being registered.
 * <p>
 * Only a module's {@code src} is searched — a module being a directory at the root with a {@code pom.xml}
 * — so suite files a checkout holds outside the modules, and build output, play no part, and the test
 * sees the same files on every machine.
 */
class SuiteSchemaFixturesTest {

    /** An editor reads no included file: to a schema, {@code !include x} is the text {@code x}. */
    private static final IncludeSource AS_TEXT = (path, from) -> new SourceDocument("\"" + path + "\"", path);

    /** Fixtures with a shape error, by path from the repository root, and where the schema must report it. */
    private static final Map<String, String> EXPECTED_TO_FAIL = Map.of(
            "brat-cli/src/test/resources/cli/broken.brat.yaml", "/requests/0",
            "brat-junit/src/test/resources/suites/broken/broken.brat.yaml", "/requests/0",
            "brat-integration-tests/src/test/resources/suites/broken/unknown-key.brat.yaml", "/requests/0",
            "brat-integration-tests/src/test/resources/suites/broken/mis-indented-body.brat.yaml",
                    "/requests/0/requestDefinition/headers/body");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Schema schema;

    @BeforeAll
    static void compileSchema() {
        schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(SuiteSchema.json(), InputFormat.JSON);
    }

    static Path root() {
        var root = System.getProperty("brat.repository.root");
        assertThat(root)
                .as("the system property brat.repository.root, set by surefire")
                .isNotBlank();
        return Path.of(root);
    }

    static Stream<String> suiteFiles() throws IOException {
        return filesEndingWith(".brat.yaml");
    }

    /**
     * Every file in a module's sources whose name ends with {@code suffix}, by path from the repository root,
     * sorted.
     *
     * @param suffix the end of the file name
     * @return the files
     * @throws IOException if a directory cannot be listed
     */
    static Stream<String> filesEndingWith(String suffix) throws IOException {
        var root = root();
        var found = new ArrayList<String>();
        for (var sources : moduleSources(root)) {
            try (var files = Files.walk(sources)) {
                found.addAll(files.filter(path -> path.getFileName().toString().endsWith(suffix))
                        .map(path -> root.relativize(path).toString().replace('\\', '/'))
                        .toList());
            }
        }
        return found.stream().sorted();
    }

    /** The {@code src} directory of every module at the repository root. */
    private static List<Path> moduleSources(Path root) throws IOException {
        try (var children = Files.list(root)) {
            return children.filter(child -> Files.isRegularFile(child.resolve("pom.xml")))
                    .map(module -> module.resolve("src"))
                    .filter(Files::isDirectory)
                    .toList();
        }
    }

    private static List<String> errorLocations(String relativePath) throws IOException {
        var yaml = Files.readString(root().resolve(relativePath), StandardCharsets.UTF_8);
        var tree = asAnEditorSeesIt(YamlComposer.compose(yaml, YamlLimits.SUITE, relativePath, AS_TEXT)
                .root());
        return schema.validate(tree).stream()
                .map(error -> error.getInstanceLocation().toString())
                .toList();
    }

    /**
     * A composed tree as an editor hands it to a schema: as JSON, each {@code !remove} a {@code null}.
     *
     * @param root a composed tree
     * @return the JSON tree
     */
    static JsonNode asAnEditorSeesIt(Object root) {
        return JSON.valueToTree(withoutRemoveMarkers(root));
    }

    private static Object withoutRemoveMarkers(Object value) {
        if (value instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<Object, Object>();
            for (var entry : map.entrySet()) {
                copy.put(entry.getKey(), withoutRemoveMarkers(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(SuiteSchemaFixturesTest::withoutRemoveMarkers)
                    .toList();
        }
        return value == RemoveMarker.INSTANCE ? null : value;
    }

    @Test
    void asAnEditorSeesIt_turnsEachRemoveMarkerIntoNull() {
        // given
        var tree = YamlComposer.compose("a:\n  b: !remove\n  c: [x]\n", YamlLimits.SUITE)
                .root();

        // when
        var json = asAnEditorSeesIt(tree);

        // then
        assertThat(json.toString()).isEqualTo("{\"a\":{\"b\":null,\"c\":[\"x\"]}}");
    }

    @Test
    void suiteFiles_areFound() throws IOException {
        // when
        var files = suiteFiles().toList();

        // then
        assertThat(files).hasSizeGreaterThan(30).containsAll(EXPECTED_TO_FAIL.keySet());
    }

    @ParameterizedTest
    @MethodSource("suiteFiles")
    void suiteFile_validatesUnlessListedAsBroken(String relativePath) throws IOException {
        // when
        var locations = errorLocations(relativePath);

        // then
        var expected = EXPECTED_TO_FAIL.get(relativePath);
        if (expected == null) {
            assertThat(locations).as(relativePath).isEmpty();
        } else {
            assertThat(locations).as(relativePath).containsOnly(expected);
        }
    }
}
