/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.resolver.condition.rules;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.networknt.schema.AbsoluteIri;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaException;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.path.NodePath;
import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.util.JacksonUtils;
import dev.pbroman.brat.core.util.JsonPathUtils;
import org.apache.commons.lang3.Strings;
import tools.jackson.databind.JsonNode;

import static dev.pbroman.brat.core.util.Constants.JSON_SCHEMA_CONDITION;
import static dev.pbroman.brat.core.util.Constants.MATCHES_JSON_SCHEMA;

/**
 * Core resolver for {@code matchesJsonSchema}: whether {@code a}, of any kind and possibly {@code null}, is valid
 * against the JSON Schema {@code b}, and where it is not.
 * <p>
 * <strong>{@code b} is the schema itself</strong>, as a mapping. The draft is the one its {@code $schema} names, from
 * draft 4 to draft 2020-12, and draft 2020-12 where it names none. {@code a} is judged by its kind: the text
 * {@code "5"} is no integer, and the text of a JSON document is text and no object.
 * <p>
 * <strong>{@code format} is checked</strong>, in every draft: with {@code format: email}, a text that is no email
 * address is a difference. A format the drafts do not know, such as {@code int64}, is ignored, as is an unknown
 * keyword.
 * <p>
 * <strong>Every difference is reported</strong>, with paths that begin at {@code $}, which stands for {@code a}:
 * <ul>
 *   <li>a field {@code required} or {@code dependentRequired} asks for is a {@link Difference.Missing};</li>
 *   <li>a field or list item that is not allowed is a {@link Difference.Unexpected}: a field whose name
 *       {@code propertyNames} refuses, and anything whose schema is {@code false}, as with
 *       {@code additionalProperties: false} or {@code items: false};</li>
 *   <li>anything else is a {@link Difference.NotMet}, expecting what the schema says: the keyword with its value in
 *       JSON, such as {@code type: "string"} or {@code enum: ["a", "b"]}, or the keyword alone where its value is an
 *       object or a list holding one, as for {@code oneOf}. Text in it is quoted but not escaped.</li>
 * </ul>
 * Where no alternative of an {@code anyOf} or {@code oneOf} fits, what each of them missed is reported too. The same
 * difference is reported once, and the order of the differences is not specified.
 * <p>
 * <strong>A schema that cannot be used is an error, not a difference</strong>, so {@code !matchesJsonSchema} does not
 * hold either:
 * <ul>
 *   <li>one that is not valid in its own draft, such as {@code type: strnig}. This is checked first, whatever
 *       {@code a} is;</li>
 *   <li>one whose {@code $schema} names no known draft;</li>
 *   <li>one with a {@code $ref} to something that is not in the schema itself: another file, a URL or a definition
 *       that does not exist. <strong>Nothing is ever read or fetched for it.</strong> The one exception is a draft's
 *       own schema, which is built in. A {@code $ref} is only looked up when the comparison gets to it, so one under a
 *       field that {@code a} does not have goes unnoticed;</li>
 *   <li>one that refers to itself without end, such as {@code $ref: "#"} at the top.</li>
 * </ul>
 * <strong>A number too large for a {@code double}</strong>, which a response's {@code 1e400} is read as, is an error
 * too, wherever in {@code a} it is: its value is lost, so nothing can be said about it.
 */
public final class JsonSchemaConditionResolverRule extends AbstractConditionResolverRule {

    /** The validator, loaded when the first schema is checked: most runs check none, and loading it takes time. */
    private static final class Validator {

        static final SpecificationVersion DEFAULT_DRAFT = SpecificationVersion.DRAFT_2020_12;

        static final SchemaRegistryConfig CONFIG = SchemaRegistryConfig.builder()
                .formatAssertionsEnabled(true)
                .locale(Locale.ENGLISH)
                .build();

        static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(
                DEFAULT_DRAFT,
                registry -> registry.schemaRegistryConfig(CONFIG)
                        .schemaLoader(loader -> loader.allow(JsonSchemaConditionResolverRule::requireDraftSchema)));
    }

    /**
     * Constructs the JSON Schema condition rule with its func.
     */
    public JsonSchemaConditionResolverRule() {
        super(Map.of(MATCHES_JSON_SCHEMA, ConditionFunc.explaining((a, b, args) -> {
            var differences = differences(a, b);
            return new ConditionResult(differences.isEmpty(), differences);
        })));
    }

    /**
     * Compares a value with a schema, as the class documents it.
     *
     * @param value the value; may be {@code null}
     * @param schema the schema
     * @return every difference; empty exactly when {@code value} is valid; never {@code null}
     * @throws BratException if {@code schema} is no mapping, saying that a file is given with {@code !include} where
     *         it is text; or if it cannot be used, saying why, and for one that is not valid the path in the schema;
     *         or if {@code value} holds a number too large for a {@code double}, naming its path
     */
    private static List<Difference> differences(Object value, Object schema) {
        if (!(schema instanceof Map<?, ?> mapping)) {
            throw new BratException("'" + MATCHES_JSON_SCHEMA + "' needs a schema, written as a mapping"
                    + (schema instanceof String ? ", but b is text; a schema in a file is given with '!include'" : ""));
        }
        try {
            var schemaJson = JacksonUtils.toJson(schema, false);
            requireValid(schemaJson, draftOf(mapping));
            requireFinite(value, JsonPathUtils.ROOT);
            return Validator.REGISTRY
                    .getSchema(schemaJson, InputFormat.JSON)
                    .validate(JacksonUtils.toJson(value, false), InputFormat.JSON)
                    .stream()
                    .map(error -> difference(error, value))
                    .distinct()
                    .toList();
        } catch (SchemaException e) {
            throw new BratException("The schema of '" + MATCHES_JSON_SCHEMA + "' cannot be used: " + e.getMessage(), e);
        } catch (StackOverflowError e) {
            // The validator follows a $ref without looking for a cycle.
            throw new BratException("The schema of '" + MATCHES_JSON_SCHEMA + "' refers to itself without end", e);
        }
    }

    /** Rejects a number too large for a {@code double}: written as JSON, it would be the text {@code "Infinity"}. */
    private static void requireFinite(Object value, String path) {
        switch (value) {
            case Double number
            when !Double.isFinite(number) ->
                throw new BratException(
                        "'" + MATCHES_JSON_SCHEMA + "' cannot check the number at " + path + ", which is too large");
            case Map<?, ?> fields -> {
                for (var field : fields.entrySet()) {
                    requireFinite(field.getValue(), JsonPathUtils.field(path, String.valueOf(field.getKey())));
                }
            }
            case List<?> elements -> {
                for (var i = 0; i < elements.size(); i++) {
                    requireFinite(elements.get(i), JsonPathUtils.element(path, i));
                }
            }
            case null, default -> {
                // nothing that could be too large
            }
        }
    }

    /** The draft a schema names, or the default one; the {@code #} its name may end with is optional. */
    private static SpecificationVersion draftOf(Map<?, ?> schema) {
        // Any other kind of value is reported by the draft's own schema.
        if (!(schema.get("$schema") instanceof String named)) {
            return Validator.DEFAULT_DRAFT;
        }
        return Arrays.stream(SpecificationVersion.values())
                .filter(draft -> withoutHash(draft.getDialectId()).equals(withoutHash(named)))
                .findFirst()
                .orElseThrow(() -> new BratException("The schema of '" + MATCHES_JSON_SCHEMA + "' names '" + named
                        + "' as its '$schema', which is none of the drafts from 4 to 2020-12"));
    }

    private static String withoutHash(String dialectId) {
        return Strings.CS.removeEnd(dialectId, "#");
    }

    /** Checks a schema against its draft's own schema; without this, the validator ignores most mistakes. */
    private static void requireValid(String schemaJson, SpecificationVersion draft) {
        var problems = Validator.REGISTRY
                .getSchema(SchemaLocation.of(draft.getDialectId()))
                .validate(schemaJson, InputFormat.JSON);
        if (!problems.isEmpty()) {
            var problem = problems.getFirst();
            throw new BratException("The schema of '" + MATCHES_JSON_SCHEMA + "' is not valid at "
                    + pathOf(problem.getInstanceLocation()) + ": " + problem.getMessage());
        }
    }

    /**
     * Asked by the validator before it loads something a schema does not hold itself.
     *
     * @param iri what it is about to load
     * @return {@code true}, for a draft's own schema, which the validator has built in
     * @throws BratException for anything else
     */
    private static boolean requireDraftSchema(AbsoluteIri iri) {
        var location = iri.toString();
        if (location.startsWith("https://json-schema.org/") || location.startsWith("http://json-schema.org/")) {
            return true;
        }
        throw new BratException("The schema of '" + MATCHES_JSON_SCHEMA + "' refers to '" + location
                + "', which is not in the schema itself; nothing is fetched, so put it under '$defs'");
    }

    private static Difference difference(Error error, Object value) {
        var location = error.getInstanceLocation();
        var path = pathOf(location);
        return switch (error.getKeyword()) {
            case "required" -> new Difference.Missing(JsonPathUtils.field(path, error.getProperty()));
            // The first argument of these errors is the missing field, or the index of the item.
            case "dependentRequired" ->
                new Difference.Missing(JsonPathUtils.field(path, String.valueOf(error.getArguments()[0])));
            case "items", "additionalItems", "unevaluatedItems" ->
                new Difference.Unexpected(
                        JsonPathUtils.element(path, Integer.parseInt(String.valueOf(error.getArguments()[0]))));
            case "additionalProperties", "unevaluatedProperties", "propertyNames" ->
                new Difference.Unexpected(JsonPathUtils.field(path, error.getProperty()));
            case "false" -> new Difference.Unexpected(path);
            default -> new Difference.NotMet(path, expectation(error), valueAt(location, value));
        };
    }

    private static String pathOf(NodePath location) {
        var path = JsonPathUtils.ROOT;
        for (var i = 0; i < location.getNameCount(); i++) {
            path = location.getElement(i) instanceof Integer index
                    ? JsonPathUtils.element(path, index)
                    : JsonPathUtils.field(path, location.getName(i));
        }
        return path;
    }

    private static Object valueAt(NodePath location, Object value) {
        var current = value;
        for (var i = 0; i < location.getNameCount(); i++) {
            current = location.getElement(i) instanceof Integer index
                    ? ((List<?>) current).get(index)
                    : ((Map<?, ?>) current).get(location.getName(i));
        }
        return current;
    }

    private static String expectation(Error error) {
        // The keyword as the schema has it: for a failed contains, the error itself says minContains.
        var keyword = error.getSchemaLocation().getFragment().getName(-1);
        var expected = error.getSchemaNode();
        return expected.isObject() || expected.valueStream().anyMatch(JsonNode::isContainer)
                ? keyword
                : keyword + ": " + shown(expected);
    }

    /** A value of the schema as JSON, but with its text unescaped, so that a secret in it is still found and masked. */
    private static String shown(JsonNode node) {
        if (node.isArray()) {
            return node.valueStream()
                    .map(JsonSchemaConditionResolverRule::shown)
                    .collect(Collectors.joining(", ", "[", "]"));
        }
        return node.isString() ? "\"" + node.stringValue() + "\"" : node.toString();
    }

    @Override
    protected String category() {
        return JSON_SCHEMA_CONDITION;
    }

    @Override
    protected boolean acceptsNull(String function) {
        return true;
    }
}
