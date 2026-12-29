/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import dev.pbroman.brat.core.api.resolver.ConditionFunc;
import dev.pbroman.brat.core.resolver.condition.rules.AbstractConditionResolverRule;
import dev.pbroman.brat.core.resolver.condition.rules.StringConditionResolverRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static org.assertj.core.api.Assertions.assertThat;

class SuiteSchemaGeneratorTest {

    private static final ConditionFunc ANY = ConditionFunc.of((a, b, args) -> true);

    private static final YAMLMapper YAML = new YAMLMapper();

    /** A rule with one func of each shape the negation rule distinguishes. */
    private static final class ShapesRule extends AbstractConditionResolverRule {

        ShapesRule() {
            super(Map.of("isWithin", ANY, "contains", ANY, ">=", ANY));
        }

        @Override
        protected String category() {
            return "Shapes";
        }
    }

    /** A rule whose one func is already negative. */
    private static final class NegativeRule extends AbstractConditionResolverRule {

        NegativeRule() {
            super(Map.of("doesNotOverlap", ANY));
        }

        @Override
        protected String category() {
            return "Negative";
        }
    }

    private static List<Error> validate(ObjectNode schema, String yaml) {
        var compiled = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(schema.toString(), InputFormat.JSON);
        return compiled.validate(YAML.readTree(yaml));
    }

    private static List<Error> validate(String yaml) {
        return validate(SuiteSchemaGenerator.generate(List.of(new StringConditionResolverRule())), yaml);
    }

    private static List<Error> validateTemplate(String yaml) {
        return validate(SuiteSchemaGenerator.generateTemplate(List.of(new StringConditionResolverRule())), yaml);
    }

    private static List<String> locations(List<Error> errors) {
        return errors.stream().map(e -> e.getInstanceLocation().toString()).toList();
    }

    private static List<String> offeredFuncs(ObjectNode schema, String type) {
        var offered = new ArrayList<String>();
        for (JsonNode branch :
                schema.path("$defs").path(type).path("properties").path("func").path("anyOf")) {
            for (JsonNode name : branch.path("enum")) {
                offered.add(name.asString());
            }
        }
        return offered;
    }

    private static final String ONE_REQUEST = """
            requests:
              - name: one
                requestDefinition:
                  url: http://example.org
            """;

    // --- the document ---

    @Test
    void generate_isADraft202012SchemaOfASuite() {
        // when
        var schema = SuiteSchemaGenerator.generate(List.of());

        // then
        assertThat(schema.path("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.path("title").isString()).isTrue();
        assertThat(schema.has("$id")).isFalse();
        assertThat(schema.path("properties").has("requests")).isTrue();
    }

    @Test
    void generate_acceptsAMinimalSuite() {
        // when
        var errors = validate(ONE_REQUEST);

        // then
        assertThat(errors).isEmpty();
    }

    // --- keys ---

    @Test
    void generate_namesOneDefinitionPerBoundTypeBySimpleClassName() {
        // when
        var defs = SuiteSchemaGenerator.generate(List.of()).path("$defs");

        // then
        assertThat(defs.propertyNames())
                .contains(
                        "Request",
                        "HttpRequestDefinition",
                        "HttpBody",
                        "Auth",
                        "Condition",
                        "Assertion",
                        "ChainedCondition",
                        "ResponseActions",
                        "FlowControl",
                        "RepeatUntil");
    }

    @Test
    void generate_rejectsAnUnknownKey() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    responsActions: {}
                """);

        // then
        assertThat(errors).extracting(e -> e.getInstanceLocation().toString()).containsOnly("/requests/0");
    }

    @Test
    void generate_rejectsAFieldTheCreatorDoesNotTake() {
        // when — outcomes is a field of every interpolatable type, never a key
        var errors = validate("""
                skipCondition:
                  a: x
                  func: isEmpty
                  outcomes: {}
                """);

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsFileContentInABody() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      url: http://example.org
                      body:
                        file: payload.json
                        fileContent: "{}"
                """);

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_requiresNoKey() {
        // when
        var errors = validate("{}");

        // then
        assertThat(errors).isEmpty();
    }

    // --- maps ---

    @Test
    void generate_mapTakesAnyKey() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      url: http://example.org
                      headers:
                        X-Anything-At-All: yes please
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_mapValueIsDescribedByItsValueType() {
        // when — a mapping where a header's text belongs: the mis-indented body
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      url: http://example.org
                      headers:
                        body:
                          raw: "{}"
                """);

        // then
        assertThat(errors)
                .extracting(e -> e.getInstanceLocation().toString())
                .containsOnly("/requests/0/requestDefinition/headers/body");
    }

    @Test
    void generate_constantsTakeStructuredValues() {
        // when
        var errors = validate("""
                constants:
                  user:
                    name: John
                    roles: [admin, user]
                """);

        // then
        assertThat(errors).isEmpty();
    }

    // --- text ---

    @ParameterizedTest
    @ValueSource(strings = {"waitAfter: 50", "waitAfter: \"50\"", "waitAfter: \"${env.wait}\""})
    void generate_textAcceptsAStringOrANumber(String waitAfter) {
        // when
        var errors = validate(ONE_REQUEST + "    flowControl:\n      " + waitAfter + "\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_textAcceptsABoolean() {
        // when
        var errors = validate("followRedirects: true\n" + ONE_REQUEST);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_textRejectsASequence() {
        // when
        var errors = validate("timeout: [1, 2]\n");

        // then
        assertThat(errors).extracting(e -> e.getInstanceLocation().toString()).containsOnly("/timeout");
    }

    // --- untyped values ---

    @ParameterizedTest
    @ValueSource(strings = {"a: x", "a: 3", "a: [1, 2]", "a: {k: v}", "a: null"})
    void generate_untypedValueAcceptsAnything(String a) {
        // when
        var errors = validate("skipCondition:\n  func: isEmpty\n  " + a + "\n");

        // then
        assertThat(errors).isEmpty();
    }

    // --- enums ---

    @ParameterizedTest
    @ValueSource(strings = {"setup", "SETUP", "teardown", "MAIN"})
    void generate_enumAcceptsLowerCaseAndDeclaredCase(String phase) {
        // when
        var errors = validate(ONE_REQUEST + "    phase: " + phase + "\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_enumRejectsAnUnknownConstant() {
        // when
        var errors = validate(ONE_REQUEST + "    phase: warmup\n");

        // then
        assertThat(errors).extracting(e -> e.getInstanceLocation().toString()).containsOnly("/requests/0/phase");
    }

    // --- requestDefinition ---

    @Test
    void generate_requestDefinitionWithoutProtocolIsHttp() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      url: http://example.org
                      verb: GET
                """);

        // then — an HTTP definition has no 'verb'
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_requestDefinitionMayNameTheHttpProtocol() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      protocol: http
                      url: http://example.org
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_requestDefinitionOfAnotherProtocolIsOpen() {
        // when
        var errors = validate("""
                requests:
                  - name: one
                    requestDefinition:
                      protocol: ftp
                      host: files.example.org
                      path: /incoming
                """);

        // then
        assertThat(errors).isEmpty();
    }

    // --- body ---

    @ParameterizedTest
    @ValueSource(
            strings = {
                "raw: \"{}\"",
                "file: payload.json",
                "form: {grant_type: client_credentials}",
                "json: {username: alice, age: 30, manager: null, roles: [a]}",
                "json: [1, 2]",
                "json: \"${vars.order}\""
            })
    void generate_bodyAcceptsOneKind(String kind) {
        // when
        var errors = validate(ONE_REQUEST + "      body:\n        " + kind + "\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_bodyRejectsTwoKinds() {
        // when
        var errors = validate(ONE_REQUEST + "      body:\n        raw: \"{}\"\n        file: payload.json\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- template calls ---

    @Test
    void generate_acceptsATemplateCallAmongRequestsOfASuiteAndASubSuite() {
        // when
        var errors = validate("""
                requests:
                  - template: temp-user
                  - name: one
                subSuites:
                  - name: inner
                    requests:
                      - template: acme/problem-json
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_acceptsArgsOfAnyValueInACall() {
        // when
        var errors = validate("""
                requests:
                  - template: temp-user
                    args:
                      user: alice
                      body:
                        name: alice
                      tags: [a, b]
                      nothing: null
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsArgsThatAreNotAMapping() {
        // when
        var errors = validate("requests:\n  - template: temp-user\n    args: alice\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_acceptsARequestsKeysBesideTemplateInACall() {
        // when
        var errors = validate("""
                requests:
                  - template: temp-user
                    name: renamed
                    phase: setup
                    requestDefinition:
                      method: PUT
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsAKeyBesideTemplateThatARequestDoesNotHave() {
        // when
        var errors = validate("requests:\n  - template: temp-user\n    nmae: renamed\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_describesACallSiteKeyOfARequestAsARequestsKey() {
        // when - a phase that is none
        var errors = validate("requests:\n  - template: temp-user\n    phase: sometime\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_acceptsATemplateCallAmongAssertionsWithAnAssertionsKeys() {
        // when
        var errors = validate("""
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: problem-json
                          args:
                            status: 404
                          severity: WARN
                        - a: "${response.statusCode}"
                          func: isEqualTo
                          b: 200
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsAKeyBesideTemplateThatAnAssertionDoesNotHave() {
        // when
        var errors = validate("""
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: problem-json
                          name: renamed
                """);

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsATemplateNameThatIsNotAString() {
        // when
        var errors = validate("requests:\n  - template:\n      name: temp-user\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- cases ---

    @Test
    void generate_acceptsCasesOnARequestAndOnACall() {
        // when
        var errors = validate("""
                requests:
                  - name: read
                    cases:
                      - name: as admin
                        args:
                          role: admin
                        auth:
                          type: bearer
                  - template: read-user
                    cases:
                      - name: alice
                        id: read-alice
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_requiresANameOnACase() {
        // when
        var errors = validate("requests:\n  - name: read\n    cases:\n      - args:\n          a: 1\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsAnEmptyListOfCases() {
        // when
        var errors = validate("requests:\n  - name: read\n    cases: []\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsAKeyOnACaseThatARequestDoesNotHave() {
        // when
        var errors = validate("requests:\n  - name: read\n    cases:\n      - name: a\n        nmae: b\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsCasesInACase() {
        // when
        var errors = validate(
                "requests:\n  - name: read\n    cases:\n      - name: a\n        cases:\n          - name: b\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_acceptsASharedCaseSetBesideARequestsOwnCases() {
        // when
        var errors = validate("""
                requests:
                  - name: create
                    cases:
                      - template: invalid-usernames
                        args:
                          prefix: x
                      - name: taken
                        args:
                          username: alice
                  - template: read-user
                    cases:
                      - template: invalid-usernames
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_acceptsASuiteTemplateCallAmongSubSuitesWithASubSuitesKeys() {
        // when
        var errors = validate("""
                subSuites:
                  - template: acme/crud-resource
                    args:
                      resource: orders
                    auth:
                      type: none
                    defaults:
                      http:
                        headers:
                          X-LOB: retail
                  - name: inner
                    subSuites:
                      - template: order-flow
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsAKeyBesideTemplateThatASuiteDoesNotHave() {
        // when
        var errors = validate("subSuites:\n  - template: order-flow\n    phase: setup\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_acceptsCasesOnASubSuiteAndOnASuiteCall() {
        // when
        var errors = validate("""
                subSuites:
                  - name: order flow
                    cases:
                      - name: retail
                        args:
                          lob: retail
                        defaults:
                          http:
                            headers:
                              X-LOB: retail
                      - template: corporate-lobs
                  - template: order-flow
                    cases:
                      - name: corporate
                        auth:
                          type: none
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsCasesOnTheRootSuite() {
        // when
        var errors = validate("name: users\ncases:\n  - name: a\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsARequestsKeyOnASuiteCase() {
        // when
        var errors = validate("subSuites:\n  - name: flow\n    cases:\n      - name: a\n        phase: setup\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_requiresANameOnASuiteCase() {
        // when
        var errors = validate("subSuites:\n  - name: flow\n    cases:\n      - args:\n          a: 1\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsAKeyBesideTemplateInACasesList() {
        // when
        var errors = validate(
                "requests:\n  - name: read\n    cases:\n      - template: invalid-usernames\n        name: x\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- defaults ---

    @Test
    void generate_defaultsAcceptAnHttpRequestDefinitionOnASuiteAndASubSuite() {
        // when
        var errors = validate("""
                defaults:
                  http:
                    headers:
                      Accept: application/json
                subSuites:
                  - name: inner
                    defaults:
                      http:
                        method: POST
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_defaultsRejectAnUnknownKeyInTheHttpDefaults() {
        // when
        var errors = validate("defaults:\n  http:\n    hedaers: {}\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_defaultsAcceptAnyObjectForAnotherProtocol() {
        // when
        var errors = validate("defaults:\n  ftp:\n    passive: true\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_defaultsRejectAValueThatIsNotAnObject() {
        // when
        var errors = validate("defaults:\n  http: text\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_bodyRejectsAJsonBodyOfNullAsItsOnlyKind() {
        // when
        var errors = validate(ONE_REQUEST + "      body:\n        json: null\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_bodyAcceptsAKindOfNullBesideTheOneKind() {
        // when - json: !remove, as an editor hands it over, beside the raw body replacing it
        var errors = validate(ONE_REQUEST + "      body:\n        json: null\n        raw: plain\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_bodyRejectsTwoKindsWithValuesBesideAKindOfNull() {
        // when
        var errors = validate(
                ONE_REQUEST + "      body:\n        json: null\n        raw: plain\n        file: payload.json\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- null, which is how an editor hands over !remove ---

    @ParameterizedTest
    @ValueSource(
            strings = {
                "    phase: null\n",
                "    auth: null\n",
                "    responseActions: null\n",
                "    requestDefinition:\n      url: null\n",
                "    requestDefinition:\n      headers:\n        Accept: null\n",
                "    requestDefinition:\n      body: null\n",
                "    requestDefinition:\n      body:\n        form:\n          a: null\n"
            })
    void generate_acceptsNullForAnOptionalPropertyAndAMapValue(String key) {
        // when
        var errors = validate("requests:\n  - name: one\n" + key);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_acceptsNullForAKeyOfTheRoot() {
        // when
        var errors = validate("description: null\n" + ONE_REQUEST);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_acceptsNullForACallSiteKeyAndACaseKey() {
        // when
        var errors = validate("""
                requests:
                  - template: temp-user
                    phase: null
                  - name: read
                    cases:
                      - name: anonymous
                        auth: null
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_rejectsNullForARequiredProperty() {
        // when
        var errors = validate("""
                requests:
                  - template: null
                  - name: read
                    cases:
                      - name: null
                """);

        // then
        assertThat(locations(errors)).contains("/requests/0/template", "/requests/1/cases/0/name");
    }

    @Test
    void generate_rejectsNullAsAListItem() {
        // when
        var errors = validate("requests:\n  - null\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- templated twins and placeholders ---

    @Test
    void generate_definesATemplatedTwinOfEveryDefinitionWithItsKeys() {
        // when
        var defs = SuiteSchemaGenerator.generate(List.of()).path("$defs");

        // then
        var originals = defs.propertyNames().stream()
                .filter(name -> !name.startsWith("Templated") && !name.equals("Placeholder"))
                .toList();
        assertThat(originals).isNotEmpty();
        for (var name : originals) {
            assertThat(defs.path("Templated" + name).path("properties").propertyNames())
                    .as(name)
                    .containsExactlyInAnyOrderElementsOf(
                            defs.path(name).path("properties").propertyNames());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{user}}", "{{ user }}", "{{}}", "{{a b}}"})
    void generate_placeholderIsOneWholePlaceholder(String text) {
        // given
        var placeholder = SuiteSchemaGenerator.generate(List.of()).path("$defs").path("Placeholder");

        // when
        var errors = validate((ObjectNode) placeholder, "\"" + text + "\"");

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a{{user}}", "{{user}}b", "{{a}}{{b}}", "{user}", "user", "{{a{b}}"})
    void generate_placeholderRejectsAStringThatIsNotOneWholePlaceholder(String text) {
        // given
        var placeholder = SuiteSchemaGenerator.generate(List.of()).path("$defs").path("Placeholder");

        // when
        var errors = validate((ObjectNode) placeholder, "\"" + text + "\"");

        // then
        assertThat(errors).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "    phase: \"{{phase}}\"\n",
                "    auth: \"{{auth}}\"\n",
                "    requestDefinition:\n      url: http://x\n      body: \"{{body}}\"\n",
                "    requestDefinition:\n      url: http://x\n      headers: \"{{headers}}\"\n",
                "    responseActions:\n      assertions:\n        - \"{{check}}\"\n"
            })
    void generate_acceptsAPlaceholderWhereNoStringIsInARequestWithCases(String key) {
        // when
        var errors = validate("requests:\n  - name: read\n" + key + "    cases:\n      - name: a\n");

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"    phase: \"{{phase}}\"\n", "    auth: \"{{auth}}\"\n"})
    void generate_rejectsAPlaceholderWhereNoStringIsInARequestWithoutCases(String key) {
        // when
        var errors = validate("requests:\n  - name: read\n" + key);

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_rejectsAStringThatIsNotOneWholePlaceholderInARequestWithCases() {
        // when
        var errors = validate("requests:\n  - name: read\n    phase: \"setup-{{x}}\"\n    cases:\n      - name: a\n");

        // then
        assertThat(locations(errors)).contains("/requests/0/phase");
    }

    @Test
    void generate_acceptsAPlaceholderInACallASubSuiteAndASuiteCallWithCases() {
        // when
        var errors = validate("""
                requests:
                  - template: read-user
                    phase: "{{phase}}"
                    cases:
                      - name: a
                subSuites:
                  - name: flow
                    defaults: "{{defaults}}"
                    cases:
                      - name: a
                  - template: crud
                    auth: "{{auth}}"
                    cases:
                      - name: a
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_checksKeysInARequestWithCasesAsInAnyRequest() {
        // when
        var errors = validate("requests:\n  - name: read\n    nmae: typo\n    cases:\n      - name: a\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generate_bodyRejectsNoKind() {
        // when
        var errors = validate(ONE_REQUEST + "      body: {}\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    // --- func ---

    @Test
    void generate_funcOffersEachFuncAndItsNegation() {
        // when
        var schema = SuiteSchemaGenerator.generate(List.of(new ShapesRule()));

        // then
        assertThat(offeredFuncs(schema, "Condition"))
                .containsExactly(">=", "contains", "isNotWithin", "isWithin", "notContains");
    }

    @Test
    void generate_funcOffersNoNegationOfANameThatIsAlreadyNegative() {
        // when
        var schema = SuiteSchemaGenerator.generate(List.of(new NegativeRule()));

        // then
        assertThat(offeredFuncs(schema, "Condition")).containsExactly("doesNotOverlap");
    }

    @Test
    void generate_funcIsOfferedOnConditionsAssertionsAndChainedConditions() {
        // when
        var schema = SuiteSchemaGenerator.generate(List.of(new ShapesRule()));

        // then
        assertThat(offeredFuncs(schema, "Assertion")).isEqualTo(offeredFuncs(schema, "Condition"));
        assertThat(offeredFuncs(schema, "ChainedCondition")).isEqualTo(offeredFuncs(schema, "Condition"));
    }

    @Test
    void generate_funcListsANameOfferedByTwoRulesOnce() {
        // when
        var schema = SuiteSchemaGenerator.generate(List.of(new ShapesRule(), new ShapesRule()));

        // then
        assertThat(offeredFuncs(schema, "Condition")).doesNotHaveDuplicates().hasSize(5);
    }

    @Test
    void generate_funcAcceptsANameNoRuleOffers() {
        // given — a plugin's func, or another spelling of a core one
        var schema = SuiteSchemaGenerator.generate(List.of(new ShapesRule()));

        // when
        var errors = validate(schema, "skipCondition:\n  func: isWithinDistanceOf\n  a: x\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generate_funcOrderOfRulesDoesNotMatter() {
        // given
        var shapes = new ShapesRule();
        var string = new StringConditionResolverRule();

        // when
        var forwards = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generate(List.of(shapes, string)));
        var backwards = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generate(List.of(string, shapes)));

        // then
        assertThat(forwards).isEqualTo(backwards);
    }

    // --- the template schema ---

    @Test
    void generateTemplate_isADraft202012SchemaWithItsOwnTitle() {
        // when
        var schema = SuiteSchemaGenerator.generateTemplate(List.of());

        // then
        assertThat(schema.path("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.path("title").asString())
                .isNotBlank()
                .isNotEqualTo(
                        SuiteSchemaGenerator.generate(List.of()).path("title").asString());
        assertThat(schema.has("$id")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "requests:\n  - name: one\n    requestDefinition:\n      url: http://x\n",
                "assertions:\n  - a: x\n    func: isEqualTo\n    b: y\n",
                "cases:\n  - name: empty\n    args:\n      username: \"\"\n",
                "subSuites:\n  - name: flow\n    requests: []\n"
            })
    void generateTemplate_acceptsEachKind(String list) {
        // when
        var errors = validateTemplate("args:\n  user:\n" + list);

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"requests", "assertions", "cases", "subSuites"})
    void generateTemplate_acceptsAnEmptyList(String kind) {
        // when
        var errors = validateTemplate(kind + ": []\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generateTemplate_rejectsTwoKinds() {
        // when
        var errors = validateTemplate("requests: []\nassertions: []\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generateTemplate_rejectsNoKind() {
        // when
        var errors = validateTemplate("args:\n  user:\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generateTemplate_rejectsAKeyAtTheRootThatIsNeitherArgsNorAKind() {
        // when
        var errors = validateTemplate("name: x\nrequests: []\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generateTemplate_acceptsArgsWithAndWithoutAValue() {
        // when
        var errors = validateTemplate("""
                args:
                  user:
                  username: "{{user}}"
                  _count-2: 3
                  tags: [a, b]
                requests: []
                """);

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1x", "a b", "a.b", "\"\""})
    void generateTemplate_rejectsAnArgNameThatIsNotAName(String name) {
        // when
        var errors = validateTemplate("args:\n  " + name + ": x\nrequests: []\n");

        // then
        assertThat(errors).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "requests:\n  - template: other\n    args:\n      user: \"{{user}}\"\n    phase: setup\n",
                "assertions:\n  - template: problem-json\n    severity: \"{{severity}}\"\n",
                "cases:\n  - template: other-set\n",
                "subSuites:\n  - template: crud\n    auth: \"{{auth}}\"\n"
            })
    void generateTemplate_acceptsACallInEachKind(String list) {
        // when
        var errors = validateTemplate(list);

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "requests:\n  - \"{{request}}\"\n",
                "requests:\n  - name: x\n    phase: \"{{phase}}\"\n",
                "requests:\n  - name: x\n    auth: \"{{auth}}\"\n",
                "requests:\n  - name: x\n    requestDefinition:\n      url: http://x\n      body: \"{{body}}\"\n",
                "requests:\n  - name: x\n    requestDefinition:\n      url: http://x\n      body:\n"
                        + "        form: \"{{form}}\"\n",
                "requests:\n  - name: x\n    responseActions:\n      setVars: \"{{vars}}\"\n",
                "assertions:\n  - a: x\n    func: isEqualTo\n    b: y\n    severity: \"{{severity}}\"\n",
                "subSuites:\n  - name: flow\n    requests: \"{{requests}}\"\n"
            })
    void generateTemplate_acceptsAPlaceholderWhereNoStringIsAccepted(String list) {
        // when
        var errors = validateTemplate(list);

        // then
        assertThat(errors).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "requests:\n  - name: x\n    phase: \"setup-{{x}}\"\n",
                "requests:\n  - name: x\n    auth: \"bearer {{token}}\"\n"
            })
    void generateTemplate_rejectsAStringThatIsNotOneWholePlaceholderWhereNoStringIsAccepted(String list) {
        // when
        var errors = validateTemplate(list);

        // then
        assertThat(errors).isNotEmpty();
    }

    @Test
    void generateTemplate_checksARequestsKeysAsTheSuiteSchemaDoes() {
        // when
        var errors = validateTemplate("requests:\n  - name: x\n    nmae: typo\n");

        // then
        assertThat(locations(errors)).isNotEmpty();
    }

    @Test
    void generateTemplate_sharedCaseRequiresANameAndTakesOnlyArgs() {
        // when
        var errors = validateTemplate("""
                cases:
                  - args:
                      username: ""
                  - name: empty
                    requestDefinition:
                      url: http://x
                """);

        // then
        assertThat(locations(errors)).contains("/cases/0", "/cases/1");
    }

    @Test
    void generateTemplate_acceptsNullForAnOptionalProperty() {
        // when
        var errors = validateTemplate("requests:\n  - template: other\n    phase: null\n");

        // then
        assertThat(errors).isEmpty();
    }

    @Test
    void generateTemplate_definitionsAreTheSuiteSchemasTemplatedOnesAndItsPlaceholderPlusSharedCase() {
        // given
        var rules = List.<AbstractConditionResolverRule>of(new ShapesRule());
        var suiteDefs = SuiteSchemaGenerator.generate(rules).path("$defs");

        // when
        var templateDefs = SuiteSchemaGenerator.generateTemplate(rules).path("$defs");

        // then
        var shared = templateDefs.propertyNames().stream()
                .filter(name -> !name.equals("SharedCase"))
                .toList();
        assertThat(shared)
                .containsExactlyInAnyOrderElementsOf(suiteDefs.propertyNames().stream()
                        .filter(name -> name.startsWith("Templated") || name.equals("Placeholder"))
                        .toList());
        for (var name : shared) {
            assertThat(templateDefs.path(name)).as(name).isEqualTo(suiteDefs.path(name));
        }
        assertThat(templateDefs.has("SharedCase")).isTrue();
    }

    @Test
    void generateTemplate_refersOnlyToItsOwnDefinitions() {
        // when
        var schema = SuiteSchemaGenerator.generateTemplate(List.of());

        // then
        var refs = new ArrayList<String>();
        collectRefs(schema, refs);
        assertThat(refs).isNotEmpty().allSatisfy(ref -> {
            assertThat(ref).startsWith("#/$defs/");
            assertThat(schema.path("$defs").has(ref.substring("#/$defs/".length())))
                    .as(ref)
                    .isTrue();
        });
    }

    @Test
    void generateTemplate_isDeterministic() {
        // when
        var first = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generateTemplate(List.of(new ShapesRule())));
        var second = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generateTemplate(List.of(new ShapesRule())));

        // then
        assertThat(first).isEqualTo(second);
    }

    @Test
    void generateTemplate_returnsAFreshNodeEachCall() {
        // given
        var first = SuiteSchemaGenerator.generateTemplate(List.of());

        // when
        first.put("title", "changed");

        // then
        assertThat(SuiteSchemaGenerator.generateTemplate(List.of())
                        .path("title")
                        .asString())
                .isNotEqualTo("changed");
    }

    private static void collectRefs(JsonNode node, List<String> refs) {
        if (node.isObject()) {
            for (var name : node.propertyNames()) {
                var child = node.path(name);
                if (name.equals("$ref") && child.isString()) {
                    refs.add(child.asString());
                } else {
                    collectRefs(child, refs);
                }
            }
        } else if (node.isArray()) {
            for (var child : node) {
                collectRefs(child, refs);
            }
        }
    }

    // --- determinism and rendering ---

    @Test
    void generate_isDeterministic() {
        // when
        var first = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generate(List.of(new ShapesRule())));
        var second = SuiteSchemaGenerator.render(SuiteSchemaGenerator.generate(List.of(new ShapesRule())));

        // then
        assertThat(first).isEqualTo(second);
    }

    @Test
    void generate_returnsAFreshNodeEachCall() {
        // given
        var first = SuiteSchemaGenerator.generate(List.of());

        // when
        first.put("title", "changed");

        // then
        assertThat(SuiteSchemaGenerator.generate(List.of()).path("title").asString())
                .isNotEqualTo("changed");
    }

    @Test
    void render_indentsByTwoAndEndsInOneNewline() {
        // given
        var schema = YAML.createObjectNode();
        schema.putObject("a").put("b", 1);

        // when
        var text = SuiteSchemaGenerator.render(schema);

        // then
        assertThat(text).isEqualTo("{\n  \"a\" : {\n    \"b\" : 1\n  }\n}\n");
    }

    // --- the path of an included file, which is how an editor hands over !include ---

    @ParameterizedTest
    @ValueSource(
            strings = {
                "tags: a.yaml\n",
                "constants: a.yaml\n",
                "requests: a.yaml\n",
                "requests:\n  - a.yaml\n",
                "subSuites:\n  - ../a.yml\n",
                "defaults: a.yaml\n",
                "defaults:\n  http: a.yaml\n",
                "requests:\n  - auth: a.json\n",
                "requests:\n  - cases: a.yaml\n",
                "requests:\n  - cases:\n      - a.yaml\n",
                "requests:\n  - template: t\n    args: a.yaml\n",
                "requests:\n  - requestDefinition: classpath:shared/a.yaml\n",
                "requests:\n  - requestDefinition:\n      headers: a.yaml\n",
                "requests:\n  - requestDefinition:\n      body: a.yaml\n",
                "requests:\n  - requestDefinition:\n      body:\n        form: a.yaml\n",
                "requests:\n  - responseActions:\n      assertions: a.yaml\n",
                "requests:\n  - responseActions:\n      assertions:\n        - a.yaml\n",
                "requests:\n  - responseActions:\n      assertions:\n        - args: a.yaml\n"
            })
    void generate_acceptsTheIncludedPathWhereAMappingOrAListBelongs(String yaml) {
        // when / then
        assertThat(validate(yaml)).isEmpty();
        // and - in a twin
        assertThat(validate("subSuites:\n  - name: s\n    cases:\n      - name: a\n" + yaml.indent(4)))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"basic", "a.txt", "a.yaml.bak", ".json", "{{x}}.yaml", "${env.x}.json"})
    void generate_rejectsAnyOtherTextWhereAMappingBelongs(String text) {
        // when
        var errors = validate("requests:\n  - auth: \"" + text + "\"\n");

        // then
        assertThat(locations(errors)).containsOnly("/requests/0/auth");
    }

    @Test
    void generate_rejectsAnIncludedPathWhereAFixedChoiceBelongs() {
        // when
        var errors = validate("requests:\n  - phase: a.yaml\n");

        // then
        assertThat(locations(errors)).containsOnly("/requests/0/phase");
    }

    @Test
    void generate_reportsAnErrorInAMappingWhereItIs() {
        // when
        var errors = validate("requests:\n  - auth:\n      typ: basic\n");

        // then
        assertThat(errors).hasSize(1);
        assertThat(locations(errors)).containsExactly("/requests/0/auth");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "args: a.yaml\nrequests: []\n",
                "requests: a.yaml\n",
                "assertions:\n  - a.yaml\n",
                "cases:\n  - a.yaml\n",
                "requests:\n  - auth: a.yaml\n"
            })
    void generateTemplate_acceptsTheIncludedPathWhereAMappingOrAListBelongs(String yaml) {
        // when / then
        assertThat(validateTemplate(yaml)).isEmpty();
    }

    // --- short assertions ---

    private static String withAssertion(String assertion) {
        return "requests:\n  - responseActions:\n      assertions:\n        - " + assertion + "\n";
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "${response.statusCode}: 201",
                "${response.json.$}: { id: x, tags: [a, 1, null] }",
                "${response.json.$}: [1, 2]",
                "Bearer ${vars.token}: x",
                "{ \"${response.body}\": x, message: m, severity: WARN, args: { a: 1 }, chain: [{ func: isNull }] }",
                "{ template: is-ok, \"${response.statusCode}\": 204 }",
                "{ template: is-ok, \"${response.statusCode}\": null }"
            })
    void generate_acceptsAShortAssertion(String assertion) {
        // when / then
        assertThat(validate(withAssertion(assertion))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "response.statusCode: 201",
                "$response.statusCode: 201",
                "{ \"${response.statusCode}\": 201, sevrity: WARN }",
                "{ template: is-ok, response.statusCode: 204 }"
            })
    void generate_marksAnAssertionsKeyThatHoldsNoToken(String assertion) {
        // when
        var errors = validate(withAssertion(assertion));

        // then
        assertThat(errors).hasSize(1);
        assertThat(locations(errors)).containsExactly("/requests/0/responseActions/assertions/0");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "skipCondition:\n  ${env.stage}: prod\n",
                "requests:\n  - skipCondition:\n      ${env.stage}: prod\n",
                "requests:\n  - flowControl:\n      repeatUntil:\n        condition:\n          ${response.body}: x\n",
                "requests:\n  - responseActions:\n      assertions:\n        - func: isNull\n          chain:\n"
                        + "            - ${vars.x}: 1\n"
            })
    void generate_marksTheShortFormWhereNoAssertionStands(String yaml) {
        // when / then
        assertThat(validate(yaml)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "assertions:\n  - ${response.statusCode}: \"{{status}}\"\n",
                "assertions:\n  - ${response.json.$.{{field}}}: x\n    severity: \"{{severity}}\"\n",
                "assertions:\n  - template: is-ok\n    ${response.statusCode}: 204\n",
                "requests:\n  - responseActions:\n      assertions:\n        - ${response.statusCode}: 200\n"
            })
    void generateTemplate_acceptsAShortAssertion(String yaml) {
        // when / then
        assertThat(validateTemplate(yaml)).isEmpty();
    }
}
