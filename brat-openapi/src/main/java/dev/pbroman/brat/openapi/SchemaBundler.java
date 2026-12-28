/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.openapi;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.networknt.schema.SpecificationVersion;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.openapi.OpenApiDocument.ResponseSchema;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import static dev.pbroman.brat.openapi.OpenApiLoader.REF;

/**
 * Turns the schemas an OpenAPI document gives its responses into JSON Schemas of draft 2020-12, each
 * holding everything it refers to.
 * <p>
 * <strong>What a schema becomes.</strong> A mapping that begins with {@code $schema}, then holds the
 * schema's own keywords, then, under {@code $defs}, every schema it refers to, directly or through
 * another, each once. A definition is named by the last part of its reference, every character but an ASCII
 * letter, a digit, {@code .}, {@code _} and {@code -} made a {@code _}, a name already taken by another
 * reference getting {@code -2}, {@code -3}…; every {@code $ref} points at its definition. A schema that
 * leads back to itself is a definition too, and the top then only refers to it.
 * <p>
 * <strong>Only what checks something is kept</strong>, that is, the keywords of draft 2020-12 that a value can fail.
 * Descriptions, examples, defaults, {@code discriminator}, extensions and keywords nobody knows are left
 * out. A <code>${</code> in a text is written <code>$${</code>, so that a suite reads it as text.
 * <p>
 * <strong>In OpenAPI 3.0</strong>, where schemas differ from JSON Schema:
 * <ul>
 *   <li>{@code nullable: true} allows {@code null}: added to the schema's {@code type} and {@code enum}, or,
 *       where it has no {@code type} or combines others with {@code allOf}, {@code anyOf}, {@code oneOf} or
 *       {@code not}, as {@code anyOf} the schema and {@code type: "null"};</li>
 *   <li>{@code exclusiveMinimum: true} makes the {@code minimum} an {@code exclusiveMinimum}, and
 *       {@code exclusiveMaximum: true} the {@code maximum} likewise; {@code false} is left out;</li>
 *   <li>whatever stands beside a {@code $ref} is ignored. In 3.1 and 3.2 it counts.</li>
 * </ul>
 * <strong>A {@code writeOnly} property</strong> is never in a response, so a schema's {@code required} does
 * not name those among its own {@code properties}.
 * <p>
 * It remembers the schemas it has read, so an instance serves one document and one thread.
 */
final class SchemaBundler {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String DEFS = "$defs";

    /** The keywords whose value is a schema. */
    private static final Set<String> SCHEMA = Set.of(
            "not",
            "if",
            "then",
            "else",
            "items",
            "contains",
            "additionalProperties",
            "propertyNames",
            "unevaluatedItems",
            "unevaluatedProperties");

    /** The keywords whose value is a list of schemas. */
    private static final Set<String> SCHEMA_LIST = Set.of("allOf", "anyOf", "oneOf", "prefixItems");

    /** The keywords whose value is a mapping from names to schemas. */
    private static final Set<String> SCHEMA_MAP = Set.of("properties", "patternProperties", "dependentSchemas");

    /** The keywords whose value is no schema. */
    private static final Set<String> LITERAL = Set.of(
            "type",
            "enum",
            "const",
            "multipleOf",
            "maximum",
            "exclusiveMaximum",
            "minimum",
            "exclusiveMinimum",
            "maxLength",
            "minLength",
            "pattern",
            "maxItems",
            "minItems",
            "uniqueItems",
            "maxContains",
            "minContains",
            "maxProperties",
            "minProperties",
            "required",
            "dependentRequired",
            "format");

    /** The keywords that may still refuse a {@code null} the {@code type} allows. */
    private static final List<String> COMBINING = List.of("allOf", "anyOf", "oneOf", "not");

    private final JsonNode document;
    private final boolean openApi30;
    private final Map<String, ResponseSchema> bundled = new HashMap<>();
    private final Map<String, Definition> definitions = new HashMap<>();
    private final Map<String, String> names = new HashMap<>();
    private final Set<String> takenNames = new HashSet<>();

    /** A schema converted, and the references it holds. */
    private record Definition(JsonNode schema, Set<String> references) {}

    /**
     * Constructs a bundler for the schemas of one document.
     *
     * @param document the OpenAPI document, its {@code openapi} version included; never {@code null}
     */
    SchemaBundler(JsonNode document) {
        this.document = document;
        this.openApi30 = document.path("openapi").asString("").startsWith("3.0");
    }

    /**
     * Bundles one response's schema, as the class describes it.
     * <p>
     * The result is the same instance for each schema that is only a reference to the same one. A schema
     * that is {@code true} becomes one that allows anything, and {@code false} one that allows nothing.
     * Whether the outcome is a valid JSON Schema is not checked: a keyword with a value it cannot have
     * is kept as it is.
     *
     * @param schema the schema as the document has it; never {@code null}
     * @param location its JSON pointer in the document, for a message ({@code #/paths/…/schema})
     * @return the schema; or, with a {@link ResponseSchema#problem()}, none, where a {@code $ref} in it
     *         leaves the document, points at nothing or leads only back to itself, or where it uses
     *         {@code $dynamicRef}; or where it is no mapping. Never {@code null}
     */
    ResponseSchema bundle(JsonNode schema, String location) {
        try {
            var current = schema;
            var origin = location;
            String name = null;
            var seen = new HashSet<String>();
            while (isOnlyReference(current)) {
                var reference = reference(current, origin);
                current = OpenApiLoader.target(document, reference, origin);
                if (!seen.add(reference)) {
                    throw leadsBack(reference);
                }
                origin = reference;
                name = lastPart(reference);
            }
            var known = bundled.get(origin);
            if (known == null) {
                known = new ResponseSchema(name, selfContained(current, origin), null);
                bundled.put(origin, known);
            }
            return known;
        } catch (BratException e) {
            return new ResponseSchema(null, null, e.getMessage());
        }
    }

    private ObjectNode selfContained(JsonNode schema, String location) {
        var top = definition(schema, location);
        var used = new LinkedHashSet<String>();
        var open = new ArrayDeque<>(top.references());
        while (!open.isEmpty()) {
            var reference = open.poll();
            if (used.add(reference)) {
                open.addAll(definitionOf(reference, location).references());
            }
        }
        var result = JSON.createObjectNode();
        result.put("$schema", SpecificationVersion.DRAFT_2020_12.getDialectId());
        if (used.contains(location)) {
            result.put(REF, pointerTo(location));
        } else if (top.schema() instanceof ObjectNode object) {
            result.setAll(object);
        } else if (top.schema().isBoolean() && !top.schema().asBoolean()) {
            result.putObject("not");
        } else if (!top.schema().isBoolean()) {
            throw new BratException("Expected a mapping at " + location);
        }
        if (!used.isEmpty()) {
            var defs = result.putObject(DEFS);
            for (var reference : used) {
                defs.set(nameOf(reference), definitionOf(reference, location).schema());
            }
        }
        return result;
    }

    private Definition definitionOf(String reference, String location) {
        var known = definitions.get(reference);
        return known != null ? known : definition(OpenApiLoader.target(document, reference, location), reference);
    }

    private Definition definition(JsonNode schema, String location) {
        var known = definitions.get(location);
        if (known == null) {
            var references = new LinkedHashSet<String>();
            known = new Definition(converted(schema, location, references), references);
            definitions.put(location, known);
        }
        return known;
    }

    /** One schema with what is in it, its references pointing at definitions and added to {@code references}. */
    private JsonNode converted(JsonNode schema, String location, Set<String> references) {
        if (!schema.isObject()) {
            return schema;
        }
        if (schema.has("$dynamicRef")) {
            throw new BratException("The $dynamicRef at " + location + " is not read");
        }
        var result = JSON.createObjectNode();
        if (schema.has(REF)) {
            var reference = reference(schema, location);
            requireAnEnd(reference, location);
            references.add(reference);
            result.put(REF, pointerTo(reference));
            if (openApi30) {
                return result;
            }
        }
        for (var entry : schema.properties()) {
            var keyword = entry.getKey();
            var value = entry.getValue();
            var at = location + "/" + keyword;
            if (SCHEMA.contains(keyword)) {
                result.set(keyword, converted(value, at, references));
            } else if (SCHEMA_LIST.contains(keyword) && value.isArray()) {
                var list = result.putArray(keyword);
                for (var i = 0; i < value.size(); i++) {
                    list.add(converted(value.get(i), at + "/" + i, references));
                }
            } else if (SCHEMA_MAP.contains(keyword) && value.isObject()) {
                var map = result.putObject(keyword);
                for (var member : value.properties()) {
                    map.set(member.getKey(), converted(member.getValue(), at + "/" + member.getKey(), references));
                }
            } else if (LITERAL.contains(keyword) || SCHEMA_LIST.contains(keyword) || SCHEMA_MAP.contains(keyword)) {
                result.set(keyword, escaped(value));
            }
        }
        withoutWriteOnly(schema, result, location);
        if (!openApi30) {
            return result;
        }
        exclusive(schema, result, "minimum", "exclusiveMinimum");
        exclusive(schema, result, "maximum", "exclusiveMaximum");
        return isTrue(schema.get("nullable")) ? nullable(result) : result;
    }

    /** Removes from {@code required} the schema's own properties that are {@code writeOnly}. */
    private void withoutWriteOnly(JsonNode schema, ObjectNode result, String location) {
        var required = schema.get("required");
        var properties = schema.get("properties");
        if (required == null || !required.isArray() || properties == null) {
            return;
        }
        var kept = JSON.createArrayNode();
        for (var name : required) {
            var property = name.isString() ? properties.get(name.asString()) : null;
            if (property == null || !isWriteOnly(property, location)) {
                kept.add(escaped(name));
            }
        }
        if (kept.isEmpty()) {
            result.remove("required");
        } else {
            result.set("required", kept);
        }
    }

    /** Whether a property, or what it refers to, is {@code writeOnly}; its references are known to end. */
    private boolean isWriteOnly(JsonNode property, String location) {
        var current = property;
        while (!isTrue(current.get("writeOnly")) && current.has(REF)) {
            current = OpenApiLoader.target(document, reference(current, location), location);
        }
        return isTrue(current.get("writeOnly"));
    }

    /**
     * Follows a reference through schemas that are references themselves, which must lead to one that is not:
     * a validator would follow a circle without end.
     */
    private void requireAnEnd(String first, String location) {
        var seen = new HashSet<String>();
        var reference = first;
        var target = OpenApiLoader.target(document, reference, location);
        while (target.has(REF)) {
            if (!seen.add(reference)) {
                throw leadsBack(reference);
            }
            var at = reference;
            reference = reference(target, at);
            target = OpenApiLoader.target(document, reference, at);
        }
    }

    private static BratException leadsBack(String reference) {
        return new BratException("The reference '" + reference + "' leads back to itself");
    }

    private static void exclusive(JsonNode schema, ObjectNode result, String limit, String exclusive) {
        var flag = schema.get(exclusive);
        if (flag == null || !flag.isBoolean()) {
            return;
        }
        result.remove(exclusive);
        if (flag.asBoolean() && schema.has(limit)) {
            result.set(exclusive, schema.get(limit));
            result.remove(limit);
        }
    }

    private static JsonNode nullable(ObjectNode schema) {
        if (schema.isEmpty()) {
            return schema;
        }
        var type = schema.get("type");
        if (type == null || !type.isString() || COMBINING.stream().anyMatch(schema::has)) {
            var either = JSON.createObjectNode();
            var alternatives = either.putArray("anyOf");
            alternatives.add(schema);
            alternatives.addObject().put("type", "null");
            return either;
        }
        schema.set("type", JSON.createArrayNode().add(type).add("null"));
        if (schema.get("enum") instanceof ArrayNode values
                && values.valueStream().noneMatch(JsonNode::isNull)) {
            values.addNull();
        }
        return schema;
    }

    /** A copy of a value, every <code>${</code> in its texts escaped. */
    private static JsonNode escaped(JsonNode value) {
        if (value.isString()) {
            return StringNode.valueOf(value.asString().replace("${", "$${"));
        }
        if (value.isArray()) {
            var list = JSON.createArrayNode();
            for (var element : value) {
                list.add(escaped(element));
            }
            return list;
        }
        if (value.isObject()) {
            var map = JSON.createObjectNode();
            for (var member : value.properties()) {
                map.set(member.getKey(), escaped(member.getValue()));
            }
            return map;
        }
        return value;
    }

    /** Whether a schema says nothing but where it is: in 3.1 and later, a keyword beside the reference counts. */
    private boolean isOnlyReference(JsonNode schema) {
        return schema.has(REF)
                && (openApi30
                        || schema.propertyNames().stream()
                                .noneMatch(keyword -> SCHEMA.contains(keyword)
                                        || SCHEMA_LIST.contains(keyword)
                                        || SCHEMA_MAP.contains(keyword)
                                        || LITERAL.contains(keyword)
                                        || "$dynamicRef".equals(keyword)));
    }

    private static String reference(JsonNode schema, String location) {
        var reference = schema.get(REF);
        if (!reference.isString()) {
            throw new BratException("Expected text at " + location + "/" + REF);
        }
        return reference.asString();
    }

    private static boolean isTrue(JsonNode value) {
        return value != null && value.isBoolean() && value.asBoolean();
    }

    private static String lastPart(String reference) {
        return reference.substring(reference.lastIndexOf('/') + 1);
    }

    private String pointerTo(String reference) {
        return "#/" + DEFS + "/" + nameOf(reference);
    }

    private String nameOf(String reference) {
        var known = names.get(reference);
        if (known == null) {
            var name = lastPart(reference).replaceAll("[^A-Za-z0-9._-]", "_");
            known = ImportNames.unique(List.of(name), "-", takenNames).getFirst();
            takenNames.add(known);
            names.put(reference, known);
        }
        return known;
    }
}
