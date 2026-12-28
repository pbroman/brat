/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import dev.pbroman.brat.core.launch.Launch;
import dev.pbroman.brat.core.launch.LaunchReader;
import dev.pbroman.brat.core.runner.Brat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The assertions and files an import adds for the schemas of responses. Every suite is written to disk
 * and loaded, its files included, as a run does.
 */
class ResponseSchemasTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String MATCHES = "matchesJsonSchema";

    @TempDir
    private Path temp;

    private static Scaffold imported(String spec, boolean responseSchemas) {
        return OpenApiImporter.scaffold(
                "openapi: 3.0.3\ninfo: { title: Orders }\n" + spec,
                "orders.yaml",
                new ImportOptions(10, responseSchemas));
    }

    /** An operation whose {@code status} response has {@code content}, in flow style. */
    private static String operation(String path, String method, String status, String content) {
        return "  " + path + ":\n    " + method + ":\n      summary: " + method + path.replace("/", " ")
                + "\n      responses: { \"" + status + "\": { description: d, content: " + content + " } }\n";
    }

    private static String json(String schema) {
        return "{ application/json: { schema: " + schema + " } }";
    }

    private static List<String> files(Scaffold scaffold) {
        return scaffold.files().keySet().stream()
                .filter(file -> file.startsWith("schemas/"))
                .toList();
    }

    private static String suite(Scaffold scaffold) {
        return scaffold.files().get(scaffold.suiteFile());
    }

    private void assertLoads(Scaffold scaffold) throws IOException {
        var directory = temp.resolve("out");
        ScaffoldWriter.write(scaffold, directory);
        try (var brat = Brat.builder().build()) {
            var launch = new LaunchReader(brat.loader(), brat.environmentReader())
                    .read(Launch.of(directory.resolve(scaffold.suiteFile()).toString())
                            .withEnvironment(scaffold.environments().getFirst()));
            assertThat(launch.suite()).isNotNull();
        }
    }

    @Test
    void scaffold_checksTheBodyAgainstTheSchemaInAFile() throws IOException {
        // when
        var scaffold =
                imported("paths:\n" + operation("/a", "get", "200", json("{ type: string, nullable: true }")), true);

        // then
        assertThat(suite(scaffold).lines().map(String::strip))
                .containsSequence(
                        "- a: \"${response.json.$}\"", "func: matchesJsonSchema", "b: !include schemas/get-a.json");
        assertThat(files(scaffold)).containsExactly("schemas/get-a.json");
        assertThat(JSON.readTree(scaffold.files().get("schemas/get-a.json"))).isEqualTo(JSON.readTree("""
                {"$schema": "https://json-schema.org/draft/2020-12/schema", "type": ["string", "null"]}
                """));
        assertThat(scaffold.notes()).noneMatch(note -> note.message().contains("schema"));
        assertLoads(scaffold);
    }

    @Test
    void scaffold_checksNoBodyUnlessAsked() {
        // given - a reference it could not follow
        var paths = "paths:\n" + operation("/a", "get", "200", json("{ $ref: other.yaml }"));

        // when
        var scaffold = imported(paths, false);

        // then
        assertThat(suite(scaffold)).doesNotContain(MATCHES, "schema");
        assertThat(files(scaffold)).isEmpty();
    }

    @Test
    void scaffold_writesOneFileForASchemaSeveralResponsesReferTo() throws IOException {
        // given
        var reference = json("{ $ref: '#/components/schemas/OrderItem' }");
        var spec = "paths:\n" + operation("/a", "get", "200", reference) + operation("/b", "post", "201", reference)
                + "components: { schemas: { OrderItem: { type: object } } }\n";

        // when
        var scaffold = imported(spec, true);

        // then
        assertThat(files(scaffold)).containsExactly("schemas/orderitem.json");
        assertThat(suite(scaffold).split("!include schemas/orderitem.json", -1)).hasSize(3);
        assertLoads(scaffold);
    }

    @Test
    void scaffold_givesEachSchemaAFileOfItsOwn() throws IOException {
        // given
        var spec = "paths:\n" + operation("/a", "get", "200", json("{ $ref: '#/components/schemas/get-b' }"))
                + operation("/b", "get", "200", json("{ type: string }"))
                + "components: { schemas: { get-b: { type: object } } }\n";

        // when
        var scaffold = imported(spec, true);

        // then
        assertThat(files(scaffold)).containsExactly("schemas/get-b.json", "schemas/get-b-2.json");
        assertLoads(scaffold);
    }

    @Test
    void scaffold_readsAResponseThroughItsReference() {
        // given
        var spec = """
                paths:
                  /a: { get: { responses: { "200": { $ref: "#/components/responses/R" } } } }
                components:
                  responses:
                    R: { description: d, content: { application/problem+json; v=1: { schema: { type: object } } } }
                """;

        // when / then
        assertThat(files(imported(spec, true))).hasSize(1);
    }

    @Test
    void scaffold_usesTheFirstOfSeveralJsonMediaTypes() {
        // given
        var content = "{ text/plain: { schema: { type: boolean } }, application/hal+json: { schema: { type: object } },"
                + " application/json: { schema: { type: string } } }";

        // when
        var scaffold = imported("paths:\n" + operation("/a", "get", "200", content), true);

        // then
        assertThat(JSON.readTree(scaffold.files().get("schemas/get-a.json"))
                        .get("type")
                        .asString())
                .isEqualTo("object");
    }

    @Test
    void scaffold_checksNoBodyWhereTheSpecGivesNoSchemaForIt() {
        // given
        var schema = json("{ type: string }");
        var spec = "paths:\n" + operation("/a", "head", "200", schema) + operation("/b", "get", "2XX", schema)
                + operation("/c", "get", "404", schema)
                + operation("/d", "get", "200", "{ text/plain: { schema: {} } }")
                + operation("/e", "get", "200", "{ application/json: { example: 1 } }")
                + "  /f: { get: { responses: { \"204\": { description: d } } } }\n";

        // when
        var scaffold = imported(spec, true);

        // then
        assertThat(suite(scaffold)).doesNotContain(MATCHES);
        assertThat(files(scaffold)).isEmpty();
    }

    @Test
    void scaffold_leavesOutASchemaThatCannotBeUsed() throws IOException {
        // given
        var spec = "paths:\n" + operation("/a", "get", "200", json("{ $ref: other.yaml }"))
                + operation("/b", "get", "200", json("{ properties: { id: { type: strnig } } }"))
                + operation("/c", "get", "200", json("{ type: string }"))
                + "  /d: { get: { summary: get d, responses: { \"200\": { $ref: \"#/nope\" } } } }\n";

        // when
        var scaffold = imported(spec, true);

        // then - the import goes on, and says so in the suite and in a note
        assertThat(files(scaffold)).containsExactly("schemas/get-c.json");
        assertThat(suite(scaffold).lines().filter(line -> line.contains("# the response's schema is left out: ")))
                .hasSize(3);
        assertThat(scaffold.notes().stream()
                        .map(Scaffold.Note::message)
                        .filter(message -> message.contains("schema is left out")))
                .satisfiesExactly(
                        a -> assertThat(a).startsWith("\"get a\"").contains("'other.yaml'"),
                        b -> assertThat(b).startsWith("\"get b\"").contains("$.properties.id.type"),
                        d -> assertThat(d).startsWith("\"get d\"").contains("'#/nope'"));
        assertLoads(scaffold);
    }

    @Test
    void scaffold_leavesOutWhatASuiteCannotInclude() throws IOException {
        // given - 400,000 values twice, then a file of more than 3 MB, then a small one
        var spec = JSON.createObjectNode();
        spec.put("openapi", "3.1.0").putObject("info").put("title", "Large");
        var schemas = spec.putObject("components").putObject("schemas");
        var many = schemas.putObject("Many").putArray("enum");
        for (var i = 0; i < 400_000; i++) {
            many.add(i % 10);
        }
        schemas.putObject("Long").putArray("enum").add("x".repeat(3 * 1024 * 1024));
        schemas.putObject("Small").put("type", "string");
        var paths = spec.putObject("paths");
        for (var name : List.of("Many", "Many", "Many", "Long", "Small")) {
            paths.putObject("/p" + paths.size())
                    .putObject("get")
                    .putObject("responses")
                    .putObject("200")
                    .putObject("content")
                    .putObject("application/json")
                    .putObject("schema")
                    .put("$ref", "#/components/schemas/" + name);
        }

        // when
        var scaffold = OpenApiImporter.scaffold(spec.toString(), "large.json", new ImportOptions(10, true));

        // then
        assertThat(files(scaffold)).containsExactly("schemas/many.json", "schemas/small.json");
        assertThat(suite(scaffold).split("!include schemas/many.json", -1)).hasSize(3);
        assertThat(scaffold.notes().stream()
                        .map(Scaffold.Note::message)
                        .filter(message -> message.contains("schema is left out")))
                .satisfiesExactly(
                        third -> assertThat(third).contains("1000000 values"),
                        fourth -> assertThat(fourth).contains("3 MB"));
        assertLoads(scaffold);
    }

    @Test
    void scaffold_namesNoEnvironmentAfterTheSchemas() {
        // when
        var scaffold = imported("servers: [{ url: 'http://x', description: schemas }]\npaths: {}\n", false);

        // then
        assertThat(scaffold.environments()).containsExactly("schemas-2");
    }
}
