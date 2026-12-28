/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import java.util.List;

import dev.pbroman.brat.openapi.OpenApiDocument.ResponseSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static org.assertj.core.api.Assertions.assertThat;

class SchemaBundlerTest {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private static final String LOCATION = "#/paths/~1x/get/schema";

    /** Bundles {@code schema} in a document of {@code version} with these component schemas. */
    private static ResponseSchema bundle(String version, String schema, String components) {
        var document = YAML.readTree("openapi: " + version + "\ncomponents:\n  schemas:\n" + components.indent(4));
        return new SchemaBundler(document).bundle(YAML.readTree(schema), LOCATION);
    }

    /** What {@code schema} becomes, less its {@code $schema}. */
    private static JsonNode bundled(String version, String schema, String components) {
        var result = bundle(version, schema, components);
        assertThat(result.problem()).isNull();
        var bundled = (ObjectNode) result.schema();
        assertThat(bundled.propertyNames().iterator().next()).isEqualTo("$schema");
        assertThat(bundled.remove("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        return bundled;
    }

    private static JsonNode yaml(String text) {
        return YAML.readTree(text);
    }

    // --- references ---

    @Test
    void bundle_writesTheSchemaAReferenceNamesAtTheTop() {
        // given
        var components = "Order: { type: object }";

        // when
        var result = bundle("3.0.3", "$ref: '#/components/schemas/Order'", components);

        // then
        assertThat(result.name()).isEqualTo("Order");
        assertThat(result.schema().get("type").asString()).isEqualTo("object");
        assertThat(result.schema().has("$defs")).isFalse();
    }

    @Test
    void bundle_namesNoSchemaWrittenInTheResponse() {
        // when / then
        assertThat(bundle("3.0.3", "type: string", "").name()).isNull();
    }

    @Test
    void bundle_followsAReferenceToAReferenceAndTakesTheLastName() {
        // when
        var result = bundle("3.0.3", "$ref: '#/components/schemas/A'", """
                A: { $ref: "#/components/schemas/B" }
                B: { type: string }
                """);

        // then
        assertThat(result.name()).isEqualTo("B");
        assertThat(result.schema().get("type").asString()).isEqualTo("string");
    }

    @Test
    void bundle_putsEverySchemaReferredToUnderDefsOnce() {
        // when
        var schema = bundled("3.0.3", """
                type: array
                items: { $ref: "#/components/schemas/Order" }
                """, """
                Order:
                  type: object
                  properties:
                    from: { $ref: "#/components/schemas/Address" }
                    to: { $ref: "#/components/schemas/Address" }
                Address: { type: object }
                Unused: { type: string }
                """);

        // then
        assertThat(schema).isEqualTo(yaml("""
                type: array
                items: { $ref: "#/$defs/Order" }
                $defs:
                  Order:
                    type: object
                    properties:
                      from: { $ref: "#/$defs/Address" }
                      to: { $ref: "#/$defs/Address" }
                  Address: { type: object }
                """));
    }

    @Test
    void bundle_makesASchemaThatLeadsBackToItselfADefinition() {
        // when
        var schema = bundled("3.0.3", "$ref: '#/components/schemas/Node'", """
                Node:
                  type: object
                  properties:
                    next: { $ref: "#/components/schemas/Node" }
                """);

        // then
        assertThat(schema).isEqualTo(yaml("""
                $ref: "#/$defs/Node"
                $defs:
                  Node:
                    type: object
                    properties:
                      next: { $ref: "#/$defs/Node" }
                """));
    }

    @Test
    void bundle_givesDefinitionsNamesOfTheirOwn() {
        // when
        var schema = bundled("3.0.3", """
                allOf:
                  - { $ref: "#/components/schemas/a~1b" }
                  - { $ref: "#/components/schemas/id" }
                  - { $ref: "#/components/schemas/x/properties/id" }
                """, """
                a/b: { type: object }
                id: { type: string }
                x: { properties: { id: { type: integer } } }
                """);

        // then
        assertThat(schema).isEqualTo(yaml("""
                allOf:
                  - { $ref: "#/$defs/a_1b" }
                  - { $ref: "#/$defs/id" }
                  - { $ref: "#/$defs/id-2" }
                $defs:
                  a_1b: { type: object }
                  id: { type: string }
                  id-2: { type: integer }
                """));
    }

    @Test
    void bundle_returnsTheSameInstanceForTheSameSchema() {
        // given
        var bundler = new SchemaBundler(yaml("""
                openapi: 3.0.3
                components: { schemas: { Order: { type: object } } }
                """));
        var reference = yaml("$ref: '#/components/schemas/Order'");

        // when / then
        assertThat(bundler.bundle(reference, "#/a")).isSameAs(bundler.bundle(reference, "#/b"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"other.yaml#/Order", "https://example.com/order.json", "#/components/schemas/Nope"})
    void bundle_reportsAReferenceItCannotFollow(String reference) {
        // when - at the top, and through another schema
        var top = bundle("3.0.3", "$ref: '" + reference + "'", "");
        var nested = bundle(
                "3.0.3",
                "$ref: '#/components/schemas/Order'",
                "Order: { properties: { x: { $ref: '" + reference + "' } } }");

        // then
        for (var result : List.of(top, nested)) {
            assertThat(result.schema()).isNull();
            assertThat(result.problem()).contains("'" + reference + "'");
        }
        assertThat(top.problem()).contains(LOCATION);
    }

    @Test
    void bundle_reportsAReferenceThatLeadsOnlyBackToItself() {
        // given
        var circle = """
                A: { $ref: "#/components/schemas/B" }
                B: { $ref: "#/components/schemas/A" }
                """;

        // when - at the top, and within a schema
        var top = bundle("3.0.3", "$ref: '#/components/schemas/A'", circle);
        var nested = bundle(
                "3.1.0",
                "{ required: [x], properties: { x: { $ref: '#/components/schemas/A', minLength: 1 } } }",
                circle);

        // then
        for (var result : List.of(top, nested)) {
            assertThat(result.schema()).isNull();
            assertThat(result.problem()).contains("leads back to itself");
        }
    }

    @Test
    void bundle_reportsWhatIsNoSchema() {
        // when / then
        assertThat(bundle("3.0.3", "5", "").problem()).contains("mapping").contains(LOCATION);
        assertThat(bundle("3.0.3", "items: { $ref: 5 }", "").problem()).contains(LOCATION + "/items/$ref");
    }

    @Test
    void bundle_reportsADynamicReference() {
        // when / then
        assertThat(bundle("3.1.0", "items: { $dynamicRef: '#node' }", "").problem())
                .contains("$dynamicRef");
    }

    // --- what is kept ---

    @Test
    void bundle_keepsOnlyWhatChecksSomething() {
        // when
        var schema = bundled("3.1.0", """
                title: An order
                description: Costs ${amount}
                type: object
                x-internal: true
                example: { description: a }
                properties:
                  description: { type: string, default: x, examples: [y], deprecated: true, readOnly: true }
                  kind: { enum: [a, b], xml: { name: k } }
                discriminator: { propertyName: kind }
                additionalProperties: false
                """, "");

        // then - a property may be called description
        assertThat(schema).isEqualTo(yaml("""
                type: object
                properties:
                  description: { type: string }
                  kind: { enum: [a, b] }
                additionalProperties: false
                """));
    }

    @Test
    void bundle_escapesWhatASuiteWouldReplace() {
        // when
        var schema = bundled("3.1.0", "{ enum: ['${a}', 'b'], const: { x: ['${c}'] } }", "");

        // then
        assertThat(schema).isEqualTo(yaml("{ enum: ['$${a}', 'b'], const: { x: ['$${c}'] } }"));
    }

    @Test
    void bundle_keepsAKeywordWithAValueItCannotHave() {
        // when / then
        assertThat(bundled("3.0.3", "{ type: strnig, required: true, properties: [1] }", ""))
                .isEqualTo(yaml("{ type: strnig, required: true, properties: [1] }"));
    }

    @Test
    void bundle_acceptsABooleanSchema() {
        // when / then
        assertThat(bundled("3.1.0", "true", "")).isEqualTo(yaml("{}"));
        assertThat(bundled("3.1.0", "false", "")).isEqualTo(yaml("{ not: {} }"));
        assertThat(bundled("3.1.0", "{ items: false }", "")).isEqualTo(yaml("{ items: false }"));
    }

    @Test
    void bundle_doesNotRequireAWriteOnlyProperty() {
        // when
        var schema = bundled("3.0.3", """
                required: [id, password, pin]
                properties:
                  id: { type: string }
                  password: { type: string, writeOnly: true }
                  pin: { $ref: "#/components/schemas/Pin" }
                """, "Pin: { type: string, writeOnly: true }");
        var none = bundled("3.1.0", "{ required: [password], properties: { password: { writeOnly: true } } }", "");

        // then
        assertThat(schema.get("required")).isEqualTo(yaml("[id]"));
        assertThat(schema.get("properties").has("password")).isTrue();
        assertThat(none.has("required")).isFalse();
    }

    // --- OpenAPI 3.0 ---

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{ type: string, nullable: true }|{ type: [string, 'null'] }",
                "{ type: string, nullable: false }|{ type: string }",
                "{ type: string, enum: [a], nullable: true }|{ type: [string, 'null'], enum: [a, null] }",
                "{ type: string, enum: [a, null], nullable: true }|{ type: [string, 'null'], enum: [a, null] }",
                "{ allOf: [{ type: object }], nullable: true }"
                        + "|{ anyOf: [{ allOf: [{ type: object }] }, { type: 'null' }] }",
                "{ type: object, not: { type: 'null' }, nullable: true }"
                        + "|{ anyOf: [{ type: object, not: { type: 'null' } }, { type: 'null' }] }",
                "{ enum: [a], nullable: true }|{ anyOf: [{ enum: [a] }, { type: 'null' }] }",
                "{ nullable: true }|{}",
                "{ minimum: 1, exclusiveMinimum: true }|{ exclusiveMinimum: 1 }",
                "{ maximum: 1, exclusiveMaximum: true }|{ exclusiveMaximum: 1 }",
                "{ minimum: 1, exclusiveMinimum: false }|{ minimum: 1 }",
                "{ exclusiveMinimum: true }|{}"
            })
    void bundle_convertsWhatOpenApi30WritesDifferently(String schema, String expected) {
        // when / then
        assertThat(bundled("3.0.3", schema, "")).isEqualTo(yaml(expected));
    }

    @Test
    void bundle_ignoresWhatStandsBesideAReferenceIn30Only() {
        // given
        var schema = "items: { $ref: '#/components/schemas/A', minLength: 2 }";
        var components = "A: { type: string }";

        // when / then
        assertThat(bundled("3.0.3", schema, components).get("items")).isEqualTo(yaml("{ $ref: '#/$defs/A' }"));
        assertThat(bundled("3.1.0", schema, components).get("items"))
                .isEqualTo(yaml("{ $ref: '#/$defs/A', minLength: 2 }"));
    }

    @Test
    void bundle_keepsWhatStandsBesideTheTopsReferenceIn31() {
        // given
        var components = "A: { type: string }";

        // when
        var described = bundle("3.1.0", "{ $ref: '#/components/schemas/A', description: d }", components);
        var narrowed = bundled("3.1.0", "{ $ref: '#/components/schemas/A', minLength: 2 }", components);

        // then
        assertThat(described.name()).isEqualTo("A");
        assertThat(narrowed).isEqualTo(yaml("{ $ref: '#/$defs/A', minLength: 2, $defs: { A: { type: string } } }"));
    }
}
