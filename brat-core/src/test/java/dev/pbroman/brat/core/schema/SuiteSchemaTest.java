/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.schema;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.api.resolver.ConditionResult;
import dev.pbroman.brat.core.data.Assertion;
import dev.pbroman.brat.core.data.Auth;
import dev.pbroman.brat.core.data.ChainedCondition;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.FlowControl;
import dev.pbroman.brat.core.data.HttpBody;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.RepeatUntil;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.ResponseActions;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.loader.SuiteKeys;
import dev.pbroman.brat.core.resolver.condition.rules.AbstractConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.BooleanConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.DateConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.FormatConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.JsonSchemaConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.NumberConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.ShapeConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.StringConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.TypeConditionResolverRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The committed schema: that it is what the generator produces, and that its keys are the ones the
 * binder actually binds — asked of Jackson, not of the generator's own reading of the types.
 * <p>
 * Run with {@code -Dbrat.schema.write=true} to rewrite the committed file from a fresh generation
 * instead of comparing.
 */
class SuiteSchemaTest {

    private static final Path COMMITTED = Path.of("src/main/resources/" + SuiteSchema.RESOURCE);
    private static final Path COMMITTED_TEMPLATE = Path.of("src/main/resources/" + SuiteSchema.TEMPLATE_RESOURCE);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    // Mirrors the rule list in Brat's builder: a rule added there belongs here too, or its funcs are
    // accepted but not offered.
    /** Every condition rule core ships, so every core func is offered. */
    static List<AbstractConditionResolverRule> coreRules() {
        return List.of(
                new StringConditionResolverRule(),
                new NumberConditionResolverRule(),
                new BooleanConditionResolverRule(),
                new DateConditionResolverRule(),
                new FormatConditionResolverRule(),
                new JsonConditionResolverRule(),
                new TypeConditionResolverRule(),
                new JsonSchemaConditionResolverRule(),
                new ShapeConditionResolverRule(condition -> ConditionResult.holds()));
    }

    private static String committed() {
        return SuiteSchema.json();
    }

    private static Set<String> boundKeys(Class<?> type) {
        var context = JSON._deserializationContext();
        var keys = new HashSet<String>();
        for (var property :
                context.introspectBeanDescription(JSON.constructType(type)).findProperties()) {
            if (property.couldDeserialize()) {
                keys.add(property.getName());
            }
        }
        return keys;
    }

    private static Set<String> schemaKeys(JsonNode definition) {
        return new HashSet<>(definition.path("properties").propertyNames());
    }

    @Test
    void committedSchema_isWhatTheGeneratorProduces() throws IOException {
        // given
        var generated = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generate(coreRules()));
        if (Boolean.getBoolean("brat.schema.write")) {
            Files.writeString(COMMITTED, generated, StandardCharsets.UTF_8);
        }

        // when
        var committed = committed();

        // then
        assertThat(committed)
                .as("the committed schema is stale; rerun this test with -Dbrat.schema.write=true and review the diff")
                .isEqualTo(generated);
    }

    @Test
    void committedTemplateSchema_isWhatTheGeneratorProduces() throws IOException {
        // given
        var generated = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generateTemplate(coreRules()));
        if (Boolean.getBoolean("brat.schema.write")) {
            Files.writeString(COMMITTED_TEMPLATE, generated, StandardCharsets.UTF_8);
        }

        // when
        var committed = SuiteSchema.templateJson();

        // then
        assertThat(committed)
                .as("the committed template schema is stale; rerun this test with -Dbrat.schema.write=true and"
                        + " review the diff")
                .isEqualTo(generated);
    }

    @Test
    void committedSchema_eachTemplatedTwinHasItsOriginalsKeys() throws IOException {
        // given
        var definitions = JSON.readTree(committed()).path("$defs");
        var originals = definitions.propertyNames().stream()
                .filter(name -> !name.startsWith("Templated") && !name.equals("Placeholder"))
                .toList();

        // then - so a twin's keys are the bound keys wherever its original's are
        assertThat(originals).contains("Request", "HttpRequestDefinition", "SubSuite");
        for (var name : originals) {
            assertThat(schemaKeys(definitions.path("Templated" + name)))
                    .as(name)
                    .isEqualTo(schemaKeys(definitions.path(name)));
        }
    }

    @Test
    void committedSchema_rootKeysAreTheKeysJacksonBindsOnASuite() throws IOException {
        // when
        var schema = JSON.readTree(committed());

        // then - plus the one key the loader consumes before binding
        var expected = new HashSet<>(boundKeys(Suite.class));
        expected.add(SuiteKeys.DEFAULTS);
        assertThat(schemaKeys(schema)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            classes = {
                HttpBody.class,
                Auth.class,
                Condition.class,
                Assertion.class,
                ChainedCondition.class,
                ResponseActions.class,
                FlowControl.class,
                RepeatUntil.class
            })
    void committedSchema_definitionKeysAreTheKeysJacksonBinds(Class<?> type) throws IOException {
        // when
        var definition = JSON.readTree(committed()).path("$defs").path(type.getSimpleName());

        // then
        assertThat(schemaKeys(definition)).isEqualTo(boundKeys(type));
    }

    @Test
    void committedSchema_requestKeysAreTheKeysJacksonBindsPlusCases() throws IOException {
        // given - the loader consumes cases before binding
        var expected = boundKeys(Request.class);
        expected.add(SuiteKeys.CASES);

        // when
        var definition = JSON.readTree(committed()).path("$defs").path("Request");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_requestCaseKeysAreTheKeysJacksonBindsOnARequestPlusArgs() throws IOException {
        // given
        var expected = boundKeys(Request.class);
        expected.add(SuiteKeys.ARGS);

        // when
        var definition = JSON.readTree(committed()).path("$defs").path("RequestCase");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_subSuiteKeysAreTheKeysJacksonBindsOnASuitePlusDefaultsAndCases() throws IOException {
        // given - the loader consumes defaults and cases before binding
        var expected = boundKeys(Suite.class);
        expected.add(SuiteKeys.DEFAULTS);
        expected.add(SuiteKeys.CASES);

        // when
        var definition = JSON.readTree(committed()).path("$defs").path("SubSuite");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_suiteCaseKeysAreTheKeysJacksonBindsOnASuitePlusDefaultsAndArgs() throws IOException {
        // given
        var expected = boundKeys(Suite.class);
        expected.add(SuiteKeys.DEFAULTS);
        expected.add(SuiteKeys.ARGS);

        // when
        var definition = JSON.readTree(committed()).path("$defs").path("SuiteCase");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_suiteCallKeysAreASubSuitesKeysPlusTemplateAndArgs() throws IOException {
        // given
        var expected = boundKeys(Suite.class);
        expected.add(SuiteKeys.DEFAULTS);
        expected.add(SuiteKeys.CASES);
        expected.add(SuiteKeys.TEMPLATE);
        expected.add(SuiteKeys.ARGS);

        // when
        var definition = JSON.readTree(committed()).path("$defs").path("SuiteTemplateCall");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_aCaseCallHoldsTemplateAndArgsOnly() throws IOException {
        // when - a shared case set's cases carry name and args only, so its call has nothing to change
        var definition = JSON.readTree(committed()).path("$defs").path("CaseTemplateCall");

        // then
        assertThat(schemaKeys(definition)).containsExactlyInAnyOrder(SuiteKeys.TEMPLATE, SuiteKeys.ARGS);
    }

    @ParameterizedTest
    @ValueSource(classes = {Request.class, Assertion.class})
    void committedSchema_callKeysAreTheKeysOfWhatItStandsInForPlusTemplateAndArgs(Class<?> type) throws IOException {
        // given - a request's keys include cases
        var expected = boundKeys(type);
        expected.add(SuiteKeys.TEMPLATE);
        expected.add(SuiteKeys.ARGS);
        if (type == Request.class) {
            expected.add(SuiteKeys.CASES);
        }

        // when
        var definition = JSON.readTree(committed()).path("$defs").path(type.getSimpleName() + "TemplateCall");

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }

    @Test
    void committedSchema_httpDefinitionKeysAreTheKeysJacksonBindsPlusProtocol() throws IOException {
        // given — the loader consumes protocol before binding, so Jackson never sees it
        var expected = boundKeys(HttpRequestDefinition.class);
        expected.add("protocol");

        // when
        var definition = JSON.readTree(committed()).path("$defs").path(HttpRequestDefinition.class.getSimpleName());

        // then
        assertThat(schemaKeys(definition)).isEqualTo(expected);
    }
}
