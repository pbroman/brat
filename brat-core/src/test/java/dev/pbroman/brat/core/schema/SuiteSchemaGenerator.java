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
import dev.pbroman.brat.core.data.TestSuite;
import dev.pbroman.brat.core.loader.SuiteKeys;
import dev.pbroman.brat.core.resolver.condition.rules.AbstractConditionResolverRule;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.json.JsonMapper;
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

    private SuiteSchemaGenerator() {}

    /**
     * Generates the schema of a suite document.
     * <p>
     * The document is a JSON Schema draft 2020-12 whose root describes a {@code TestSuite}, with a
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
     *       hold {@code ${...}}. It does not accept {@code null}, nor a sequence or mapping.</li>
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
     *   <li><strong>A sub-suite</strong>, an item of {@code subSuites}, is a {@code SubSuite}: the root's keys
     *       plus {@code cases}. The root takes no {@code cases}.</li>
     *   <li><strong>{@code cases}</strong> on a {@code Request}, and so on a {@code RequestTemplateCall}, is a
     *       list of at least one {@code RequestCase}: a {@code Request}'s keys but {@code cases}, plus
     *       {@code args}, a mapping of any values; {@code name} is required. On a {@code SubSuite}, and so on
     *       a {@code SuiteTemplateCall}, it is a list of at least one {@code SuiteCase}, made from a
     *       {@code SubSuite}'s keys the same way. In either, an item holding {@code template} is a
     *       {@code CaseTemplateCall} instead: {@code template}, required, and {@code args}, nothing else.</li>
     *   <li><strong>An HTTP {@code body}</strong> holds exactly one of {@code raw}, {@code file},
     *       {@code form} and {@code json}. {@code json} accepts any value but {@code null}, which the
     *       loader refuses there.</li>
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
                node.withObject("properties").putObject("json").putObject("not").put("type", "null");
                var oneOf = node.putArray("oneOf");
                for (var kind : BODY_KINDS) {
                    oneOf.addObject().putArray("required").add(kind);
                }
            }
        });
        var schema = new SchemaGenerator(config.build()).generateSchema(TestSuite.class);
        var defaults = schema.withObject("properties").putObject(SuiteKeys.DEFAULTS);
        defaults.put("type", "object");
        defaults.putObject("properties").putObject(HTTP).put("$ref", "#/$defs/HttpRequestDefinition");
        defaults.putObject("additionalProperties").put("type", "object");
        var definitions = schema.withObject("$defs");
        addCaseCall(definitions);
        addCases(definitions.withObject("Request").withObject("properties"), definitions, REQUEST_CASE);
        addCall(definitions, REQUEST_CALL, "Request");
        addCall(definitions, ASSERTION_CALL, "Assertion");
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
        return schema;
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
