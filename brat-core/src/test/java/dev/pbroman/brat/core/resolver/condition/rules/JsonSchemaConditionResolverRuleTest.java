/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.sun.net.httpserver.HttpServer;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.api.resolver.Difference.Missing;
import dev.pbroman.brat.core.api.resolver.Difference.NotMet;
import dev.pbroman.brat.core.api.resolver.Difference.Unexpected;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonSchemaConditionResolverRuleTest {

    private static final String DRAFT_7 = "http://json-schema.org/draft-07/schema#";

    private final JsonSchemaConditionResolverRule rule = new JsonSchemaConditionResolverRule();

    private static Map<String, Object> map(Object... keysAndValues) {
        var map = new LinkedHashMap<String, Object>();
        for (var i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private ConditionResult result(Object schema, Object value) {
        return rule.resolve(new Condition("matchesJsonSchema", value, schema)).orElseThrow();
    }

    private List<Difference> differences(Object schema, Object value) {
        return result(schema, value).differences();
    }

    // ---------- values ----------

    static Stream<Arguments> validValues() {
        return Stream.of(
                Arguments.of("string", "x"),
                Arguments.of("integer", 5),
                Arguments.of("integer", 5.0),
                Arguments.of("number", new BigDecimal("1.5")),
                Arguments.of("boolean", true),
                Arguments.of("null", null),
                Arguments.of("array", List.of(1)),
                Arguments.of("object", Map.of()));
    }

    @ParameterizedTest
    @MethodSource("validValues")
    void resolve_holdsForAValidValueOfAnyKind(String type, Object value) {
        // when / then
        assertThat(result(map("type", type), value)).isEqualTo(ConditionResult.holds());
    }

    static Stream<Arguments> invalidValues() {
        return Stream.of(
                Arguments.of("integer", "5"),
                Arguments.of("integer", 1.5),
                Arguments.of("string", null),
                Arguments.of("object", "{}"),
                Arguments.of("boolean", "true"));
    }

    @ParameterizedTest
    @MethodSource("invalidValues")
    void resolve_judgesAValueByItsKind(String type, Object value) {
        // when / then
        assertThat(result(map("type", type), value))
                .isEqualTo(ConditionResult.differs(new NotMet("$", "type: \"" + type + "\"", value)));
    }

    @Test
    void resolve_comparesNumbersExactly() {
        // when / then
        assertThat(differences(map("multipleOf", new BigDecimal("0.01")), new BigDecimal("19.99")))
                .isEmpty();
        assertThat(differences(map("maximum", new BigDecimal("1E+1")), 11)).hasSize(1);
    }

    // ---------- differences ----------

    @Test
    void resolve_reportsEveryDifferenceWithItsPath() {
        // given
        var schema = map(
                "type",
                "object",
                "required",
                List.of("id", "first name"),
                "properties",
                map(
                        "id", map("type", "string"),
                        "first name", map("type", "string"),
                        "status", map("enum", List.of("a", 1)),
                        "items", map("minItems", 3, "items", map("type", "number"))),
                "additionalProperties",
                false);
        var value = map("id", 5, "status", "c", "items", List.of(1, "x"), "it's", "h");

        // when / then
        assertThat(differences(schema, value))
                .containsExactlyInAnyOrder(
                        new NotMet("$.id", "type: \"string\"", 5),
                        new Missing("$['first name']"),
                        new NotMet("$.status", "enum: [\"a\", 1]", "c"),
                        new NotMet("$.items", "minItems: 3", List.of(1, "x")),
                        new NotMet("$.items[1]", "type: \"number\"", "x"),
                        new Unexpected("$['it\\'s']"));
    }

    @Test
    void resolve_reportsAFieldNothingAllowsAsUnexpected() {
        // given
        var unevaluated = map("allOf", List.of(map("properties", map("a", true))), "unevaluatedProperties", false);
        var never = map("properties", map("b", false));

        // when / then
        assertThat(differences(unevaluated, map("a", 1, "b", 2))).containsExactly(new Unexpected("$.b"));
        assertThat(differences(never, map("a", 1, "b", 2))).containsExactly(new Unexpected("$.b"));
    }

    static Stream<Arguments> schemasForbiddingItems() {
        return Stream.of(
                Arguments.of(map("prefixItems", List.of(true), "items", false)),
                Arguments.of(map("prefixItems", List.of(true), "unevaluatedItems", false)),
                Arguments.of(map("$schema", DRAFT_7, "items", List.of(true), "additionalItems", false)));
    }

    @ParameterizedTest
    @MethodSource("schemasForbiddingItems")
    void resolve_reportsEachItemThatIsNotAllowed(Object schema) {
        // when / then
        assertThat(differences(schema, List.of(1, 2, 3)))
                .containsExactlyInAnyOrder(new Unexpected("$[1]"), new Unexpected("$[2]"));
    }

    @Test
    void resolve_reportsAnItemUnderItsSchemaWhereThatIsNotFalse() {
        // when / then
        for (var keyword : List.of("items", "unevaluatedItems")) {
            assertThat(differences(map(keyword, map("type", "string")), List.of("x", 1)))
                    .contains(new NotMet("$[1]", "type: \"string\"", 1))
                    .doesNotContain(new Unexpected("$[0]"));
        }
    }

    @Test
    void resolve_reportsEachFieldAnotherFieldRequires() {
        // when / then
        assertThat(differences(map("dependentRequired", map("a", List.of("b", "c"))), map("a", 1)))
                .containsExactlyInAnyOrder(new Missing("$.b"), new Missing("$.c"));
    }

    @Test
    void resolve_reportsEachFieldWhoseNameIsRefusedAsUnexpected() {
        // when / then
        assertThat(differences(map("propertyNames", map("pattern", "^x")), map("ab", 1, "x", 2, "cd", 3)))
                .containsExactlyInAnyOrder(new Unexpected("$.ab"), new Unexpected("$.cd"));
    }

    @Test
    void resolve_reportsTheSameDifferenceOnce() {
        // given - the validator reports each missing field, but not which one it is
        var schema = map("$schema", DRAFT_7, "dependencies", map("a", List.of("b", "c")));

        // when / then
        assertThat(differences(schema, map("a", 1))).containsExactly(new NotMet("$", "dependencies", map("a", 1)));
    }

    @Test
    void resolve_reportsWhatEachAlternativeOfAnyOfMissed() {
        // given
        var schema = map("anyOf", List.of(map("type", "string"), map("required", List.of("a"))));

        // when / then
        assertThat(differences(schema, map()))
                .containsExactlyInAnyOrder(new NotMet("$", "type: \"string\"", map()), new Missing("$.a"));
    }

    @Test
    void resolve_namesTheKeywordAloneWhereItHoldsSchemas() {
        // given
        var schema = map("oneOf", List.of(map("type", "string"), map("required", List.of("a"))));

        // when / then
        assertThat(differences(schema, map()))
                .containsExactlyInAnyOrder(
                        new NotMet("$", "oneOf", map()),
                        new NotMet("$", "type: \"string\"", map()),
                        new Missing("$.a"));
        assertThat(differences(map("not", map("type", "string")), "x")).containsExactly(new NotMet("$", "not", "x"));
        assertThat(differences(map("contains", map("type", "string")), List.of(1)))
                .containsExactly(new NotMet("$", "contains", List.of(1)));
    }

    @Test
    void resolve_doesNotEscapeTextOfTheSchema() {
        // when / then
        assertThat(differences(map("const", "a\"b"), "x")).containsExactly(new NotMet("$", "const: \"a\"b\"", "x"));
    }

    // ---------- format, unknown keywords, drafts ----------

    @Test
    void resolve_checksFormatInEveryDraft() {
        // when / then
        assertThat(differences(map("format", "email"), "nope"))
                .containsExactly(new NotMet("$", "format: \"email\"", "nope"));
        assertThat(differences(map("$schema", DRAFT_7, "format", "email"), "nope"))
                .hasSize(1);
        assertThat(differences(map("format", "email"), "a@b.com")).isEmpty();
    }

    @Test
    void resolve_ignoresUnknownFormatsAndKeywords() {
        // when / then
        assertThat(differences(map("format", "int64", "example", 5), "x")).isEmpty();
    }

    @Test
    void resolve_readsTheSchemaInTheDraftItNames() {
        // given - exclusiveMaximum is a boolean in draft 4, a number since draft 6
        var draft4 = map("$schema", "http://json-schema.org/draft-04/schema#", "maximum", 5, "exclusiveMaximum", true);

        // when / then
        assertThat(differences(draft4, 4)).isEmpty();
        assertThat(differences(draft4, 5)).hasSize(1);
        assertThat(differences(map("exclusiveMaximum", 5), 5)).hasSize(1);
        assertThatThrownBy(() -> result(map("exclusiveMaximum", true), 5)).isInstanceOf(BratException.class);
    }

    @Test
    void resolve_acceptsADraftNamedWithOrWithoutItsHash() {
        // when / then
        for (var draft : List.of(DRAFT_7, DRAFT_7.replace("#", ""), "https://json-schema.org/draft/2020-12/schema")) {
            assertThat(differences(map("$schema", draft, "type", "string"), 5)).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://spec.openapis.org/oas/3.1/dialect/base", "https://json-schema.org/nope", ""})
    void resolve_failsForAnUnknownDraft(String draft) {
        // when / then
        assertThatThrownBy(() -> result(map("$schema", draft), 5))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'$schema'")
                .hasMessageContaining("'" + draft + "'");
    }

    // ---------- references ----------

    @Test
    void resolve_followsAReferenceWithinTheSchema() {
        // given
        var node = map("type", "object", "properties", map("next", map("$ref", "#/$defs/node")));
        var schema = map("$defs", map("node", node), "$ref", "#/$defs/node");
        var byId = map(
                "$id",
                "https://example.com/root",
                "$defs",
                map("x", map("$id", "https://example.com/x", "type", "string")),
                "$ref",
                "https://example.com/x");

        // when / then
        assertThat(differences(schema, map("next", map("next", 5))))
                .containsExactly(new NotMet("$.next.next", "type: \"object\"", 5));
        assertThat(differences(byId, "x")).isEmpty();
        assertThat(differences(byId, 5)).hasSize(1);
    }

    @Test
    void resolve_knowsTheDraftsOwnSchemas() {
        // when / then
        assertThat(differences(map("$ref", DRAFT_7), map("type", "string"))).isEmpty();
        assertThat(differences(map("$ref", DRAFT_7), map("type", 5))).isNotEmpty();
    }

    @Test
    void resolve_doesNotMixUpSchemasWithTheSameId() {
        // given
        var id = "https://example.com/same";
        var text = map("$id", id, "$defs", map("x", map("type", "string")), "$ref", id + "#/$defs/x");
        var number = map("$id", id, "$defs", map("x", map("type", "number")), "$ref", id + "#/$defs/x");

        // when / then
        assertThat(differences(text, "x")).isEmpty();
        assertThat(differences(number, 5)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "file:///etc/hostname",
                "classpath:dev/pbroman/brat/core/schema/brat-suite.schema.json",
                "other.json",
                "#/$defs/nope"
            })
    void resolve_refusesAReferenceOutOfTheSchema(String reference) {
        // given
        var schema = map("properties", map("a", map("$ref", reference)));

        // when / then - looked up only when the comparison gets there
        assertThat(differences(schema, map())).isEmpty();
        for (var func : List.of("matchesJsonSchema", "!matchesJsonSchema")) {
            assertThatThrownBy(() -> rule.resolve(new Condition(func, map("a", 5), schema)))
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining("'matchesJsonSchema'")
                    .hasMessageContaining(reference.replace("#", ""));
        }
    }

    @Test
    void resolve_neverSendsARequest() throws IOException {
        // given
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var schemas = List.of(
                    map("$ref", url + "/a.json"),
                    map("$id", url + "/root.json", "$ref", "a.json"),
                    map("$schema", url + "/draft", "type", "string"));

            // when / then
            for (var schema : schemas) {
                assertThatThrownBy(() -> result(schema, 5))
                        .isInstanceOf(BratException.class)
                        .hasMessageContaining(url);
            }
            assertThat(requests).hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void resolve_failsForASchemaThatRefersToItselfWithoutEnd() {
        // when / then
        assertThatThrownBy(() -> result(map("$ref", "#"), 5))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("refers to itself");
    }

    // ---------- schemas that cannot be used ----------

    static Stream<Arguments> invalidSchemas() {
        return Stream.of(
                Arguments.of(map("properties", map("id", map("type", "strnig"))), "$.properties.id.type"),
                Arguments.of(map("required", "id"), "$.required"),
                Arguments.of(map("properties", List.of(1)), "$.properties"),
                Arguments.of(map("minimum", "x"), "$.minimum"),
                Arguments.of(map("$schema", 5), "$['$schema']"),
                Arguments.of(map("pattern", "["), "$.pattern"));
    }

    @ParameterizedTest
    @MethodSource("invalidSchemas")
    void resolve_failsForASchemaThatIsNotValid(Object schema, String path) {
        // when / then - whatever a is, negated or not
        for (var func : List.of("matchesJsonSchema", "notMatchesJsonSchema")) {
            assertThatThrownBy(() -> rule.resolve(new Condition(func, 5, schema)))
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining("'matchesJsonSchema'")
                    .hasMessageContaining(path);
        }
    }

    @Test
    void resolve_needsAMappingAsTheSchema() {
        // when / then
        assertThatThrownBy(() -> result("schemas/user.json", 5))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("mapping")
                .hasMessageContaining("!include")
                .hasMessageNotContaining("user.json");
        for (var schema : Arrays.asList(List.of(1), true, null)) {
            assertThatThrownBy(() -> result(schema, 5)).isInstanceOf(BratException.class);
        }
    }

    @Test
    void resolve_takesNoArgs() {
        // when / then
        assertThatThrownBy(() -> rule.resolve(new Condition("matchesJsonSchema", 5, map(), Map.of("draft", "7"))))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("takes no args");
    }

    @Test
    void resolve_negatesWithoutDifferences() {
        // when / then
        assertThat(rule.resolve(new Condition("!matchesJsonSchema", 5, map("type", "string"))))
                .contains(ConditionResult.holds());
        assertThat(rule.resolve(new Condition("!matchesJsonSchema", "x", map("type", "string"))))
                .contains(ConditionResult.of(false));
    }

    @Test
    void resolve_failsForANumberTooLargeForADouble() {
        // given - what a response's 1e400 is read as
        var value = map("ids", List.of(1, Double.POSITIVE_INFINITY));

        // when / then - negated, it must not hold either
        for (var func : List.of("matchesJsonSchema", "!matchesJsonSchema")) {
            assertThatThrownBy(() -> new JsonSchemaConditionResolverRule()
                            .resolve(new Condition(func, value, map("type", "object"))))
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining("$.ids[1]");
        }
    }
}
