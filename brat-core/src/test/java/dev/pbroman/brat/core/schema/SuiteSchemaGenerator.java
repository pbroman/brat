/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.schema;

import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.fasterxml.classmate.ResolvedType;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.github.victools.jsonschema.generator.CustomDefinition;
import com.github.victools.jsonschema.generator.CustomPropertyDefinition;
import com.github.victools.jsonschema.generator.FieldScope;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerationContext;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.data.Assertion;
import dev.pbroman.brat.core.data.ChainedCondition;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.HttpBody;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.loader.SuiteKeys;
import dev.pbroman.brat.core.resolver.condition.rules.AbstractConditionResolverRule;
import dev.pbroman.brat.core.util.Constants;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import static dev.pbroman.brat.core.util.Constants.HTTP;

/**
 * Generates the JSON Schema of a suite document from the types the loader binds, so the schema cannot
 * describe a shape the loader does not accept.
 * <p>
 * Test code: the schema it produces is committed as the resource {@link SuiteSchema} serves, and a
 * test fails when the committed file and a fresh generation differ.
 */
final class SuiteSchemaGenerator {

    private static final String TITLE = "BRAT suite";
    private static final String TEMPLATE_TITLE = "BRAT template";
    private static final String TEMPLATED = "Templated";
    private static final String PLACEHOLDER = "Placeholder";
    private static final String SHARED_CASE = "SharedCase";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    /** The keywords that apply to an object or an array only, so constrain neither a string nor {@code null}. */
    private static final Set<String> CONTAINER_ONLY = Set.of(
            "items",
            "minItems",
            "properties",
            "patternProperties",
            "additionalProperties",
            "required",
            "propertyNames");

    private static final String DEFS = "$defs";
    private static final String REF = "#/$defs/";
    private static final String PLACEHOLDER_PATTERN = "^\\{\\{[^{}]*\\}\\}$";
    private static final Set<String> CONTAINERS = Set.of("object", "array");
    private static final String INCLUDED_PATH = "^[^{}]+\\.(json|ya?ml)$";
    /** A key holding {@link Constants#TOKEN_PREFIX}, which makes an assertion a short one. */
    private static final String SHORT_KEY = "\\$\\{";

    private static final String ARG_NAME = "^[A-Za-z_][A-Za-z0-9_-]*$";
    private static final String REQUEST_CALL = "RequestTemplateCall";
    private static final String ASSERTION_CALL = "AssertionTemplateCall";
    private static final String SUITE_CALL = "SuiteTemplateCall";
    private static final String SUB_SUITE = "SubSuite";
    private static final String REQUEST_CASE = "RequestCase";
    private static final String SUITE_CASE = "SuiteCase";
    private static final String CASE_CALL = "CaseTemplateCall";
    private static final String PROTOCOL = "protocol";
    private static final String FUNC = SuiteKeys.FUNC;
    private static final String IS = "is";
    private static final String NOT = "not";
    private static final String ALREADY_NEGATIVE = "doesNot";
    private static final Set<Class<?>> CONDITION_TYPES =
            Set.of(Condition.class, Assertion.class, ChainedCondition.class);
    private static final List<String> BODY_KINDS = List.of("raw", "file", "form", "json");
    private static final Set<String> CASE_HOLDERS = Set.of("Request", REQUEST_CALL, SUB_SUITE, SUITE_CALL);

    private SuiteSchemaGenerator() {}

    /**
     * Generates the schema of a suite document.
     * <p>
     * The document is a JSON Schema draft 2020-12 whose root describes a {@code Suite}, with a
     * {@code title} and no {@code $id}. It describes:
     * <ul>
     *   <li><strong>Keys</strong>: every object type the loader binds has one entry in {@code $defs},
     *       named by its simple class name, and its properties are exactly the parameters of the
     *       constructor the loader binds — the {@code @JsonCreator} one, or a record's canonical
     *       constructor. A field the constructor does not take ({@code outcomes},
     *       {@code fileContent}) is not a key. Every such object is closed:
     *       {@code additionalProperties: false}. No key is {@code required}.</li>
     *   <li><strong>Maps</strong> ({@code headers}, {@code setVars}, {@code args}, {@code form},
     *       {@code constants}…) take any key, each value described by the map's value type.</li>
     *   <li><strong>Text</strong>: a {@code String} accepts a string, a number or a boolean, because
     *       the loader coerces a scalar to text; this is also what lets every interpolatable field
     *       hold {@code ${...}}. It does not accept a sequence or mapping.</li>
     *   <li><strong>{@code null}</strong>, which is what an editor hands the schema for {@code !remove}, is
     *       accepted as the value of every property but a {@code required} one, and as every value of a
     *       map, since a merge may consume a {@code !remove} under any key it reaches. It is not accepted as
     *       a list item.</li>
     *   <li><strong>The path of an included file</strong> is what an editor hands the schema for
     *       {@code !include}. Wherever a mapping or a list is described, as a property's value, a map's value or a
     *       list's item, a string ending in {@code .json}, {@code .yaml} or {@code .yml} and holding no brace is
     *       accepted in its place. Any other string there is an error, as is such a path where a fixed choice
     *       belongs.</li>
     *   <li><strong>Untyped values</strong> ({@code Object}: a condition's {@code a} and {@code b}, a
     *       constant's value) accept anything.</li>
     *   <li><strong>Enums</strong> accept each constant in lower case and as declared
     *       ({@code setup}, {@code SETUP}), since the loader matches them ignoring case.</li>
     *   <li><strong>{@code requestDefinition}</strong>: when it has a {@code protocol} other than
     *       {@code http}, any object; otherwise an {@code HttpRequestDefinition}, whose properties
     *       additionally include {@code protocol} with the single value {@code http}.</li>
     *   <li><strong>{@code defaults}</strong> on a suite — the one key the loader consumes before binding,
     *       so no constructor carries it — is an object whose {@code http} key is an
     *       {@code HttpRequestDefinition} and whose other keys, another protocol's defaults, are any
     *       object.</li>
     *   <li><strong>A template call</strong> — {@code template}, the name a string; optionally
     *       {@code args}, a mapping of any values; and, as call-site keys, any key of what it stands in for,
     *       each described as there — is accepted as an item of {@code requests}, beside a {@code Request},
     *       defined once as {@code RequestTemplateCall} with a {@code Request}'s keys; and as an item of a
     *       request's {@code assertions}, beside an {@code Assertion}, defined once as
     *       {@code AssertionTemplateCall} with an {@code Assertion}'s keys; and as an item of
     *       {@code subSuites}, the root's and a sub-suite's, beside a {@code SubSuite}, defined once as
     *       {@code SuiteTemplateCall} with a {@code SubSuite}'s keys. An item holding {@code template} is
     *       checked as a call, any other as a request, an assertion or a sub-suite, so an error in either is
     *       reported against the one it is.</li>
     *   <li><strong>A short assertion</strong>, <code>${response.statusCode}: 201</code>: an {@code Assertion} and
     *       an {@code AssertionTemplateCall} also take any key that holds <code>${</code>, with any value. That
     *       such a key is the only one, stands beside no {@code a}, {@code func} or {@code b}, and has a value is
     *       not described. A {@code Condition} and a {@code ChainedCondition} do not take one.</li>
     *   <li><strong>A sub-suite</strong>, an item of {@code subSuites}, is a {@code SubSuite}: the root's keys
     *       plus {@code cases}. The root takes no {@code cases}.</li>
     *   <li><strong>{@code cases}</strong> on a {@code Request}, and so on a {@code RequestTemplateCall}, is a
     *       list of at least one {@code RequestCase}: a {@code Request}'s keys but {@code cases}, plus
     *       {@code args}, a mapping of any values; {@code name} is required. On a {@code SubSuite}, and so on
     *       a {@code SuiteTemplateCall}, it is a list of at least one {@code SuiteCase}, made from a
     *       {@code SubSuite}'s keys the same way. In either, an item holding {@code template} is a
     *       {@code CaseTemplateCall} instead: {@code template}, required, and {@code args}, nothing else.</li>
     *   <li><strong>An HTTP {@code body}</strong> holds exactly one of {@code raw}, {@code file},
     *       {@code form} and {@code json} whose value is not {@code null}, beside which any other of them may
     *       be {@code null} ({@code json: !remove} beside a {@code raw} that replaces it). {@code json}
     *       accepts any value.</li>
     *   <li><strong>Templated twins</strong>: every definition {@code X} above has a twin
     *       {@code TemplatedX}, with the same keys, {@code required} and closedness, which also accepts a
     *       placeholder where {@code X} does not accept every string. In it, every property's value, every
     *       map's values
     *       and every list's items that do not accept every string accept a {@code Placeholder} too, and
     *       every reference to a definition refers to that definition's twin. A {@code Placeholder} is a
     *       string that is one whole placeholder: <code>{{</code>, text holding no brace, <code>}}</code> —
     *       <code>{{user}}</code>, <code>{{ user }}</code>; not {@code a{{user}}}, not two of them. So
     *       {@code phase: "{{phase}}"}, {@code auth: "{{auth}}"} and {@code body: "{{body}}"} are accepted
     *       in a twin, {@code phase: "setup-{{x}}"} is not.</li>
     *   <li><strong>A request, a sub-suite or a template call holding {@code cases}</strong> — a
     *       {@code Request}, {@code RequestTemplateCall}, {@code SubSuite} or {@code SuiteTemplateCall} with
     *       the key {@code cases} — is checked against its twin, everything in it included, since its values
     *       may hold the cases' placeholders. One without {@code cases} is checked against the definition
     *       itself, so a placeholder there is accepted only where a string is.</li>
     *   <li><strong>{@code func}</strong> on a condition, an assertion and a chained condition accepts
     *       any string, and offers the funcs of {@code rules}: each name {@link
     *       AbstractConditionResolverRule#funcs()} returns, plus its negation — {@code isX} gives
     *       {@code isNotX}, a name not starting with {@code is} gives {@code notX} ({@code contains}
     *       gives {@code notContains}), and two kinds of name have none: one not starting with a letter
     *       ({@code >=}), and one already negative, starting with {@code doesNot}
     *       ({@code doesNotHaveDuplicates}).
     *       Offered names are sorted and listed once each.</li>
     * </ul>
     * The output is deterministic: the same rules give an identical {@link #render rendering}.
     *
     * @param rules the rules whose funcs are offered for completion; must not be {@code null}. Their
     *        order does not matter
     * @return the schema; a fresh node each call
     */
    static ObjectNode generate(Collection<? extends AbstractConditionResolverRule> rules) {
        var offered = offeredFuncs(rules);
        var config = new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_2020_12, OptionPreset.PLAIN_JSON)
                .with(
                        Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT,
                        Option.MAP_VALUES_AS_ADDITIONAL_PROPERTIES,
                        Option.DEFINITIONS_FOR_ALL_OBJECTS);
        config.forFields()
                .withIgnoreCheck(
                        field -> !creatorParameters(describedType(field)).contains(field.getName()));
        config.forFields().withCustomDefinitionProvider((field, context) -> funcDefinition(field, context, offered));
        config.forTypesInGeneral().withCustomDefinitionProvider(SuiteSchemaGenerator::typeDefinition);
        config.forTypesInGeneral().withTypeAttributeOverride((node, scope, context) -> {
            if (scope.getType().getErasedType() == HttpRequestDefinition.class) {
                node.withObject("properties").putObject(PROTOCOL).put("const", HTTP);
            }
            if (scope.getType().getErasedType() == HttpBody.class) {
                node.withObject("properties").putObject("json");
                var oneOf = node.putArray("oneOf");
                for (var kind : BODY_KINDS) {
                    var branch = oneOf.addObject();
                    branch.putArray("required").add(kind);
                    branch.putObject("properties")
                            .putObject(kind)
                            .putObject("not")
                            .put("type", "null");
                }
            }
        });
        var schema = new SchemaGenerator(config.build()).generateSchema(Suite.class);
        tagPattern(schema.withObject("properties"));
        tagPattern(schema.withObject(DEFS).withObject("Request").withObject("properties"));
        var defaults = schema.withObject("properties").putObject(SuiteKeys.DEFAULTS);
        defaults.put("type", "object");
        defaults.putObject("properties").putObject(HTTP).put("$ref", "#/$defs/HttpRequestDefinition");
        defaults.putObject("additionalProperties").put("type", "object");
        var definitions = schema.withObject("$defs");
        addCaseCall(definitions);
        addCases(definitions.withObject("Request").withObject("properties"), definitions, REQUEST_CASE);
        addCall(definitions, REQUEST_CALL, "Request");
        addCall(definitions, ASSERTION_CALL, "Assertion");
        for (var name : List.of("Assertion", ASSERTION_CALL)) {
            definitions.withObject(name).putObject("patternProperties").putObject(SHORT_KEY);
        }
        var rootKeys = schema.withObject("properties");
        callOrItem(rootKeys.withObject(SuiteKeys.REQUESTS), REQUEST_CALL, "Request");
        var subSuite = definitions.putObject(SUB_SUITE);
        subSuite.put("type", "object");
        var subSuiteKeys = subSuite.putObject("properties");
        subSuiteKeys.setAll(rootKeys.deepCopy());
        subSuite.put("additionalProperties", false);
        callOrItem(rootKeys.withObject(SuiteKeys.SUB_SUITES), SUITE_CALL, SUB_SUITE);
        callOrItem(subSuiteKeys.withObject(SuiteKeys.SUB_SUITES), SUITE_CALL, SUB_SUITE);
        addCases(subSuiteKeys, definitions, SUITE_CASE);
        addCall(definitions, SUITE_CALL, SUB_SUITE);
        callOrItem(
                definitions
                        .withObject("ResponseActions")
                        .withObject("properties")
                        .withObject(SuiteKeys.ASSERTIONS),
                ASSERTION_CALL,
                "Assertion");
        schema.put("title", TITLE);
        acceptNull(schema);
        includableIn(schema);
        addTemplatedTwins(schema);
        return schema;
    }

    /**
     * Holds each tag in {@code properties}' {@code tags} to {@link Constants#TAG_PATTERN}, whole.
     *
     * @param properties the properties of a suite or a request; changed in place
     */
    private static void tagPattern(ObjectNode properties) {
        properties.withObject(SuiteKeys.TAGS).withObject("items").put("pattern", "^" + Constants.TAG_PATTERN + "$");
    }

    /**
     * Generates the schema of a template document, from the same definitions as {@link #generate}.
     * <p>
     * The document is a JSON Schema draft 2020-12 with a {@code title}, its own, and no {@code $id}. It is
     * self-contained: every reference is into its own {@code $defs}. Its root is closed and holds:
     * <ul>
     *   <li><strong>{@code args}</strong>: a mapping whose keys are arg names — a letter or {@code _}, then
     *       letters, digits, {@code _} and {@code -} — and whose values are anything, {@code null} included:
     *       an arg with no value is a required one.</li>
     *   <li><strong>Exactly one list</strong>, its key the template's kind: {@code requests},
     *       {@code assertions}, {@code cases} or {@code subSuites}. It may be empty. An item holding
     *       {@code template} is a call, checked as the twin of the suite schema's call of that kind
     *       ({@code TemplatedRequestTemplateCall}, {@code TemplatedAssertionTemplateCall},
     *       {@code TemplatedCaseTemplateCall}, {@code TemplatedSuiteTemplateCall}); any other item is
     *       checked as a {@code TemplatedRequest}, a {@code TemplatedAssertion}, a {@code SharedCase} or a
     *       {@code TemplatedSubSuite}. An item may also be a {@code Placeholder}.</li>
     * </ul>
     * The path of an included file is accepted as in {@link #generate}'s schema, for {@code args} and the list too.
     * <p>
     * A {@code SharedCase} is a case of a shared case set: {@code name}, required, and {@code args}, a
     * mapping of any values, and nothing else. The {@code $defs} are every {@code Templated} definition and
     * the {@code Placeholder} of {@link #generate}'s schema for the same {@code rules}, each identical to it,
     * plus {@code SharedCase}. The output is deterministic, as {@link #generate}'s is.
     *
     * @param rules the rules whose funcs are offered for completion; must not be {@code null}. Their
     *        order does not matter
     * @return the schema; a fresh node each call
     */
    static ObjectNode generateTemplate(Collection<? extends AbstractConditionResolverRule> rules) {
        var suite = generate(rules);
        var suiteDefinitions = suite.withObject(DEFS);
        var schema = NODES.objectNode();
        schema.put("$schema", suite.path("$schema").asString());
        schema.put("type", "object");
        var keys = schema.putObject("properties");
        var args = keys.putObject(SuiteKeys.ARGS);
        args.put("type", "object");
        args.putObject("propertyNames").put("pattern", ARG_NAME);
        kindList(keys, SuiteKeys.REQUESTS, TEMPLATED + REQUEST_CALL, TEMPLATED + "Request");
        kindList(keys, SuiteKeys.ASSERTIONS, TEMPLATED + ASSERTION_CALL, TEMPLATED + "Assertion");
        kindList(keys, SuiteKeys.CASES, TEMPLATED + CASE_CALL, SHARED_CASE);
        kindList(keys, SuiteKeys.SUB_SUITES, TEMPLATED + SUITE_CALL, TEMPLATED + SUB_SUITE);
        schema.put("additionalProperties", false);
        includableIn(schema);
        var oneOf = schema.putArray("oneOf");
        for (var kind : List.of(SuiteKeys.REQUESTS, SuiteKeys.ASSERTIONS, SuiteKeys.CASES, SuiteKeys.SUB_SUITES)) {
            oneOf.addObject().putArray("required").add(kind);
        }
        schema.put("title", TEMPLATE_TITLE);
        var definitions = schema.putObject(DEFS);
        for (var name : suiteDefinitions.propertyNames()) {
            if (name.startsWith(TEMPLATED) || name.equals(PLACEHOLDER)) {
                definitions.set(name, suiteDefinitions.get(name).deepCopy());
            }
        }
        var caseKeys = suiteDefinitions.path(TEMPLATED + REQUEST_CASE).path("properties");
        var sharedCase = definitions.putObject(SHARED_CASE);
        sharedCase.put("type", "object");
        var sharedCaseKeys = sharedCase.putObject("properties");
        sharedCaseKeys.set(SuiteKeys.NAME, caseKeys.get(SuiteKeys.NAME).deepCopy());
        sharedCaseKeys.set(SuiteKeys.ARGS, caseKeys.get(SuiteKeys.ARGS).deepCopy());
        sharedCase.putArray("required").add(SuiteKeys.NAME);
        sharedCase.put("additionalProperties", false);
        return schema;
    }

    /**
     * Adds a kind's list to a template's root: items a call or an item, chosen by {@code template}, or a
     * placeholder.
     *
     * @param keys the root's properties
     * @param kind the list's key
     * @param call the call's definition name
     * @param item the item's definition name
     */
    private static void kindList(ObjectNode keys, String kind, String call, String item) {
        var list = keys.putObject(kind);
        list.put("type", "array");
        callOrItem(list, call, item);
        list.set("items", withPlaceholder(list.get("items")));
    }

    /**
     * Lets every property but a {@code required} one, and every map value, of every definition and of the
     * root accept {@code null}, as {@link #generate} says.
     *
     * @param schema the suite schema, before its twins are added; changed in place
     */
    private static void acceptNull(ObjectNode schema) {
        nullableIn(schema);
    }

    /**
     * Lets every property but a {@code required} one, and every map value, in {@code node} and everything
     * it holds accept {@code null}. An {@code if} is left alone, since it only chooses a branch.
     *
     * @param node a schema node; changed in place
     */
    private static void nullableIn(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var element : array) {
                nullableIn(element);
            }
            return;
        }
        if (!(node instanceof ObjectNode object)) {
            return;
        }
        var required = new HashSet<String>();
        for (var name : object.path("required")) {
            required.add(name.asString());
        }
        for (var name : List.copyOf(object.propertyNames())) {
            var child = object.get(name);
            if (name.equals("if")) {
                continue;
            }
            if (name.equals("properties") && child instanceof ObjectNode properties) {
                for (var key : List.copyOf(properties.propertyNames())) {
                    nullableIn(properties.get(key));
                    if (!required.contains(key)) {
                        properties.set(key, nullable(properties.get(key)));
                    }
                }
            } else if (name.equals("additionalProperties") && child instanceof ObjectNode values) {
                nullableIn(values);
                object.set(name, nullable(values));
            } else {
                nullableIn(child);
            }
        }
    }

    /**
     * {@code value}, accepting {@code null} too, in the form that leaves a validator's errors where they
     * belong: unchanged if it already accepts {@code null}; {@code null} added to its types, its {@code enum}
     * or its {@code anyOf} when that is all that constrains a value other than an object or a list; else
     * {@code null} chosen by an {@code if}, so an error in another value is reported against that value alone.
     */
    private static JsonNode nullable(JsonNode value) {
        var keywords = constraining(value);
        if (keywords.isEmpty()) {
            return value;
        }
        if (keywords.equals(Set.of("type"))) {
            var typed = (ObjectNode) value.deepCopy();
            var types = typed.putArray("type");
            if (value.get("type").isArray()) {
                for (var type : value.get("type")) {
                    types.add(type);
                }
            } else {
                types.add(value.get("type"));
            }
            types.add("null");
            return typed;
        }
        if (keywords.equals(Set.of("enum"))) {
            var listed = (ObjectNode) value.deepCopy();
            ((ArrayNode) listed.get("enum")).addNull();
            return listed;
        }
        if (keywords.equals(Set.of("anyOf"))) {
            var either = (ObjectNode) value.deepCopy();
            ((ArrayNode) either.get("anyOf")).addObject().put("type", "null");
            return either;
        }
        var choice = NODES.objectNode();
        choice.putObject("if").put("type", "null");
        choice.set("else", value);
        return choice;
    }

    /**
     * Lets every mapping and list in {@code node} be the path of an included file, as {@link #generate} says. An
     * {@code if} is left alone, since it only chooses a branch.
     *
     * @param node a schema node; changed in place
     */
    private static void includableIn(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var element : array) {
                includableIn(element);
            }
            return;
        }
        if (!(node instanceof ObjectNode object)) {
            return;
        }
        for (var name : List.copyOf(object.propertyNames())) {
            var child = object.get(name);
            if (name.equals("if")) {
                continue;
            }
            includableIn(child);
            if (name.equals("properties") && child instanceof ObjectNode properties) {
                for (var key : List.copyOf(properties.propertyNames())) {
                    properties.set(key, includable(properties.get(key)));
                }
            } else if (name.equals("additionalProperties") || name.equals("items")) {
                object.set(name, includable(child));
            }
        }
    }

    /**
     * {@code value}, accepting the path of an included file too if it describes a mapping or a list and not
     * every string. The path is chosen by an {@code if}, so an error in another value is reported against that
     * value alone.
     */
    private static JsonNode includable(JsonNode value) {
        if (!value.isObject() || !describesAContainer(value) || acceptsEveryString(value)) {
            return value;
        }
        var choice = NODES.objectNode();
        choice.putObject("if").put("type", "string").put("pattern", INCLUDED_PATH);
        choice.set("else", value);
        return choice;
    }

    /** Whether {@code value} may be an object or an array: by type, by reference, or in one of its branches. */
    private static boolean describesAContainer(JsonNode value) {
        var type = value.path("type");
        if (type.isString() && CONTAINERS.contains(type.asString()) || value.has("$ref")) {
            return true;
        }
        for (var each : type) {
            if (CONTAINERS.contains(each.asString())) {
                return true;
            }
        }
        for (var branch : value.path("anyOf")) {
            if (describesAContainer(branch)) {
                return true;
            }
        }
        return value.has("then") && describesAContainer(value.get("then"))
                || value.has("else") && describesAContainer(value.get("else"));
    }

    /**
     * Adds a {@code Templated} twin of every definition, and the {@code Placeholder} definition, and checks
     * a request, a sub-suite or a template call holding {@code cases} against its twin, as {@link #generate}
     * says.
     *
     * @param schema the suite schema, complete but for its twins; changed in place
     */
    private static void addTemplatedTwins(ObjectNode schema) {
        var definitions = schema.withObject(DEFS);
        var originals = List.copyOf(definitions.propertyNames());
        for (var name : originals) {
            var twin = definitions.get(name).deepCopy();
            toTwins(twin);
            definitions.set(TEMPLATED + name, tolerant(twin));
        }
        var placeholder = definitions.putObject(PLACEHOLDER);
        placeholder.put("type", "string");
        placeholder.put("pattern", PLACEHOLDER_PATTERN);
        casedToTwins(schema.withObject("properties"));
        for (var name : originals) {
            casedToTwins(definitions.get(name));
        }
    }

    /**
     * Points every reference in {@code node} at the referenced definition's twin.
     *
     * @param node a schema node; changed in place
     */
    private static void toTwins(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (var name : List.copyOf(object.propertyNames())) {
                var child = object.get(name);
                if (name.equals("$ref") && child.isString()) {
                    object.put(name, REF + TEMPLATED + child.asString().substring(REF.length()));
                } else {
                    toTwins(child);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (var element : array) {
                toTwins(element);
            }
        }
    }

    /**
     * Makes {@code node} accept a placeholder wherever it does not accept every string: in every property's
     * value, every map's values and every list's items, at any depth. An {@code if} is left alone.
     *
     * @param node a schema node; changed in place
     * @return {@code node}
     */
    private static JsonNode tolerant(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var element : array) {
                tolerant(element);
            }
        }
        if (!(node instanceof ObjectNode object)) {
            return node;
        }
        for (var name : List.copyOf(object.propertyNames())) {
            var child = object.get(name);
            if (name.equals("if")) {
                continue;
            }
            if (name.equals("properties") && child instanceof ObjectNode properties) {
                for (var key : List.copyOf(properties.propertyNames())) {
                    properties.set(key, withPlaceholder(tolerant(properties.get(key))));
                }
            } else if ((name.equals("additionalProperties") || name.equals("items")) && child.isObject()) {
                object.set(name, withPlaceholder(tolerant(child)));
            } else {
                tolerant(child);
            }
        }
        return object;
    }

    /**
     * {@code value}, accepting a {@code Placeholder} too: unchanged if it accepts every string, else with the
     * placeholder added to its {@code anyOf}, or an {@code anyOf} of it and the placeholder.
     */
    private static JsonNode withPlaceholder(JsonNode value) {
        if (acceptsEveryString(value)) {
            return value;
        }
        if (constraining(value).equals(Set.of("anyOf"))) {
            ((ArrayNode) value.get("anyOf")).addObject().put("$ref", REF + PLACEHOLDER);
            return value;
        }
        var either = NODES.objectNode();
        var anyOf = either.putArray("anyOf");
        anyOf.add(value);
        anyOf.addObject().put("$ref", REF + PLACEHOLDER);
        return either;
    }

    /** The keywords of {@code value} but those that apply to an object or an array only. */
    private static Set<String> constraining(JsonNode value) {
        var keywords = new HashSet<String>();
        for (var name : value.propertyNames()) {
            if (!CONTAINER_ONLY.contains(name)) {
                keywords.add(name);
            }
        }
        return keywords;
    }

    /** Whether {@code value} accepts every string: it constrains nothing, or a string alone by type. */
    private static boolean acceptsEveryString(JsonNode value) {
        var keywords = constraining(value);
        if (keywords.isEmpty()) {
            return true;
        }
        if (keywords.equals(Set.of("anyOf"))) {
            for (var branch : value.get("anyOf")) {
                if (acceptsEveryString(branch)) {
                    return true;
                }
            }
            return false;
        }
        if (!keywords.equals(Set.of("type"))) {
            return false;
        }
        var type = value.get("type");
        if (type.isArray()) {
            for (var each : type) {
                if ("string".equals(each.asString())) {
                    return true;
                }
            }
            return false;
        }
        return "string".equals(type.asString());
    }

    /**
     * Replaces every reference in {@code node} to a definition that may hold {@code cases} with a choice: its
     * twin when the value holds {@code cases}, the definition itself when not.
     *
     * @param node a schema node outside the twins; changed in place
     */
    private static void casedToTwins(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var i = 0; i < array.size(); i++) {
                var element = array.get(i);
                var holder = casedHolder(element);
                if (holder != null) {
                    array.set(i, casedChoice(element, holder));
                } else {
                    casedToTwins(element);
                }
            }
        } else if (node instanceof ObjectNode object) {
            for (var name : List.copyOf(object.propertyNames())) {
                var child = object.get(name);
                var holder = casedHolder(child);
                if (holder != null) {
                    object.set(name, casedChoice(child, holder));
                } else {
                    casedToTwins(child);
                }
            }
        }
    }

    /** The definition {@code node} refers to, if it is a lone reference to one that may hold cases. */
    private static String casedHolder(JsonNode node) {
        if (node.size() != 1 || !node.path("$ref").isString()) {
            return null;
        }
        var name = node.get("$ref").asString().substring(REF.length());
        return CASE_HOLDERS.contains(name) ? name : null;
    }

    private static ObjectNode casedChoice(JsonNode reference, String holder) {
        var choice = NODES.objectNode();
        choice.putObject("if").putArray("required").add(SuiteKeys.CASES);
        choice.putObject("then").put("$ref", REF + TEMPLATED + holder);
        choice.putObject("else").put("$ref", REF + holder);
        return choice;
    }

    /**
     * Defines the {@code CaseTemplateCall}: {@code template}, required, and {@code args}.
     *
     * @param definitions the schema's {@code $defs}
     */
    private static void addCaseCall(ObjectNode definitions) {
        var call = definitions.putObject(CASE_CALL);
        call.put("type", "object");
        var callKeys = call.putObject("properties");
        callKeys.putObject(SuiteKeys.TEMPLATE).put("type", "string");
        callKeys.putObject(SuiteKeys.ARGS).put("type", "object");
        call.putArray("required").add(SuiteKeys.TEMPLATE);
        call.put("additionalProperties", false);
    }

    /**
     * Defines a case, {@code caseName}, from the keys {@code holderKeys} of what holds it, then gives those
     * keys {@code cases}: a list of at least one such case or {@code CaseTemplateCall}.
     *
     * @param holderKeys the properties of a request or a sub-suite, without {@code cases}
     * @param definitions the schema's {@code $defs}, holding {@code CaseTemplateCall}
     * @param caseName the case's definition name
     */
    private static void addCases(ObjectNode holderKeys, ObjectNode definitions, String caseName) {
        var caseDefinition = definitions.putObject(caseName);
        caseDefinition.put("type", "object");
        var keys = caseDefinition.putObject("properties");
        keys.setAll(holderKeys.deepCopy());
        keys.putObject(SuiteKeys.ARGS).put("type", "object");
        caseDefinition.putArray("required").add(SuiteKeys.NAME);
        caseDefinition.put("additionalProperties", false);
        var cases = holderKeys.putObject(SuiteKeys.CASES);
        cases.put("type", "array");
        cases.put("minItems", 1);
        callOrItem(cases, CASE_CALL, caseName);
    }

    /**
     * Defines a template call standing in for an {@code item}: its keys, {@code template} and {@code args}.
     *
     * @param definitions the schema's {@code $defs}
     * @param name the call's definition name
     * @param item the definition name of what it stands in for, already defined
     */
    private static void addCall(ObjectNode definitions, String name, String item) {
        var call = definitions.putObject(name);
        call.put("type", "object");
        var keys = call.putObject("properties");
        keys.setAll(definitions.withObject(item).withObject("properties").deepCopy());
        keys.putObject(SuiteKeys.TEMPLATE).put("type", "string");
        keys.putObject(SuiteKeys.ARGS).put("type", "object");
        call.putArray("required").add(SuiteKeys.TEMPLATE);
        call.put("additionalProperties", false);
    }

    /**
     * Makes {@code list}'s items either a call or an {@code item}, chosen by the key {@code template}, so a
     * mistyped item is reported as an item and never as a call.
     *
     * @param list the list's schema
     * @param call the call's definition name
     * @param item the item's definition name
     */
    private static void callOrItem(ObjectNode list, String call, String item) {
        var items = list.putObject("items");
        items.putObject("if").putArray("required").add(SuiteKeys.TEMPLATE);
        items.putObject("then").put("$ref", "#/$defs/" + call);
        items.putObject("else").put("$ref", "#/$defs/" + item);
    }

    /** The type whose properties a field is collected for, which for an inherited field is the subclass. */
    private static Class<?> describedType(FieldScope field) {
        return field.getDeclaringTypeMembers().mainTypeAndOverrides().getFirst().getErasedType();
    }

    /** The parameter names of the constructor the loader binds: the {@code @JsonCreator} one, or a record's. */
    private static Set<String> creatorParameters(Class<?> type) {
        if (type.isRecord()) {
            return Arrays.stream(type.getRecordComponents())
                    .map(RecordComponent::getName)
                    .collect(Collectors.toSet());
        }
        return Arrays.stream(type.getConstructors())
                .filter(constructor -> constructor.isAnnotationPresent(JsonCreator.class))
                .findFirst()
                .map(constructor -> Arrays.stream(constructor.getParameters())
                        .map(Parameter::getName)
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    private static CustomDefinition typeDefinition(ResolvedType type, SchemaGenerationContext context) {
        var erased = type.getErasedType();
        var node = context.getGeneratorConfig().createObjectNode();
        if (erased == String.class) {
            node.putArray("type").add("string").add("number").add("boolean");
            return new CustomDefinition(
                    node, CustomDefinition.INLINE_DEFINITION, CustomDefinition.INCLUDING_ATTRIBUTES);
        }
        if (erased.isEnum()) {
            var values = node.putArray("enum");
            for (var constant : erased.getEnumConstants()) {
                var declared = ((Enum<?>) constant).name();
                var lower = declared.toLowerCase(Locale.ROOT);
                values.add(lower);
                if (!lower.equals(declared)) {
                    values.add(declared);
                }
            }
            return new CustomDefinition(
                    node, CustomDefinition.INLINE_DEFINITION, CustomDefinition.EXCLUDING_ATTRIBUTES);
        }
        if (erased == RequestDefinition.class) {
            var condition = node.putObject("if");
            condition.putArray("required").add(PROTOCOL);
            condition
                    .putObject("properties")
                    .putObject(PROTOCOL)
                    .putObject("not")
                    .put("const", HTTP);
            node.putObject("then").put("type", "object");
            node.set(
                    "else",
                    context.createDefinitionReference(context.getTypeContext().resolve(HttpRequestDefinition.class)));
            return new CustomDefinition(
                    node, CustomDefinition.DefinitionType.STANDARD, CustomDefinition.EXCLUDING_ATTRIBUTES);
        }
        return null;
    }

    private static CustomPropertyDefinition funcDefinition(
            FieldScope field, SchemaGenerationContext context, Set<String> offered) {
        if (!FUNC.equals(field.getName()) || !CONDITION_TYPES.contains(describedType(field))) {
            return null;
        }
        var node = context.getGeneratorConfig().createObjectNode();
        var anyOf = node.putArray("anyOf");
        var names = anyOf.addObject().putArray("enum");
        offered.forEach(names::add);
        anyOf.addObject().put("type", "string");
        return new CustomPropertyDefinition(node, CustomDefinition.AttributeInclusion.YES);
    }

    /** Every func the rules know, plus its negation, sorted. */
    private static Set<String> offeredFuncs(Collection<? extends AbstractConditionResolverRule> rules) {
        var offered = new TreeSet<String>();
        for (var rule : rules) {
            for (var func : rule.funcs()) {
                offered.add(func);
                negation(func).ifPresent(offered::add);
            }
        }
        return offered;
    }

    private static Optional<String> negation(String func) {
        if (func.isEmpty() || !Character.isLetter(func.charAt(0)) || func.startsWith(ALREADY_NEGATIVE)) {
            return Optional.empty();
        }
        if (func.startsWith(IS) && func.length() > IS.length() && Character.isUpperCase(func.charAt(IS.length()))) {
            return Optional.of(IS + "Not" + func.substring(IS.length()));
        }
        return Optional.of(NOT + Character.toUpperCase(func.charAt(0)) + func.substring(1));
    }

    /**
     * Renders a schema the way it is committed: pretty-printed with two-space indentation, ending in a
     * single newline.
     *
     * @param schema the schema to render; must not be {@code null}
     * @return the text of the committed file
     */
    static String render(ObjectNode schema) {
        var printer = new DefaultPrettyPrinter().withObjectIndenter(new DefaultIndenter("  ", "\n"));
        return JsonMapper.builder().build().writer().with(printer).writeValueAsString(schema) + "\n";
    }
}
