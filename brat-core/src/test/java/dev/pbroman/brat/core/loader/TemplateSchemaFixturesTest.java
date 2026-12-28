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
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every template file in a module's sources, checked against the committed template schema as the loader
 * composes it, each {@code !remove} handed over as an editor hands it: as {@code null}.
 * <p>
 * A file is expected to validate unless it is listed in {@link #EXPECTED_TO_FAIL}, with the location its
 * error must point at. A template added to any module is covered without being registered.
 */
class TemplateSchemaFixturesTest {

    /** Templates with a shape error, by path from the repository root, and where the schema must report it. */
    private static final Map<String, String> EXPECTED_TO_FAIL = Map.of();

    private static Schema schema;

    @BeforeAll
    static void compileSchema() {
        schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(SuiteSchema.templateJson(), InputFormat.JSON);
    }

    static Stream<String> templateFiles() throws IOException {
        return Stream.concat(
                        SuiteSchemaFixturesTest.filesEndingWith(".brat-template.yaml"),
                        SuiteSchemaFixturesTest.filesEndingWith(".brat-template.yml"))
                .sorted();
    }

    private static List<String> errorLocations(String relativePath) throws IOException {
        var yaml = Files.readString(SuiteSchemaFixturesTest.root().resolve(relativePath), StandardCharsets.UTF_8);
        var tree = SuiteSchemaFixturesTest.asAnEditorSeesIt(
                YamlComposer.compose(yaml, YamlLimits.SUITE).root());
        return schema.validate(tree).stream()
                .map(error -> error.getInstanceLocation().toString())
                .toList();
    }

    @Test
    void templateSchema_namesArgsByTheLoadersGrammar() {
        // when
        var pattern = JsonMapper.builder()
                .build()
                .readTree(SuiteSchema.templateJson())
                .path("properties")
                .path(SuiteKeys.ARGS)
                .path("else")
                .path("propertyNames")
                .path("pattern")
                .asString();

        // then
        assertThat(pattern).isEqualTo("^" + Placeholders.NAME.pattern() + "$");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{{user}}",
                "{{ user }}",
                "{{}}",
                "{{a b}}",
                "a{{user}}",
                "{{user}}b",
                " {{user}}",
                "{{a}}{{b}}",
                "{{a{b}}",
                "{user}",
                "user",
                ""
            })
    void templateSchema_placeholderIsOneWholePlaceholderByTheLoadersGrammar(String text) {
        // given - one placeholder spanning the text, named or not: whether it names an arg is the loader's to say
        var placeholders = Placeholders.scan(text);
        var whole = placeholders.size() == 1
                && placeholders.getFirst().start() == 0
                && placeholders.getFirst().end() == text.length();
        var placeholder = JsonMapper.builder()
                .build()
                .readTree(SuiteSchema.templateJson())
                .path("$defs")
                .path("Placeholder");
        var compiled = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(placeholder.toString(), InputFormat.JSON);

        // when
        var errors =
                compiled.validate(JsonMapper.builder().build().getNodeFactory().stringNode(text));

        // then
        assertThat(errors.isEmpty()).as(text).isEqualTo(whole);
    }

    @Test
    void templateFiles_areFound() throws IOException {
        // when
        var files = templateFiles().toList();

        // then
        assertThat(files).isNotEmpty().containsAll(EXPECTED_TO_FAIL.keySet());
    }

    @ParameterizedTest
    @MethodSource("templateFiles")
    void templateFile_validatesUnlessListedAsBroken(String relativePath) throws IOException {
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
