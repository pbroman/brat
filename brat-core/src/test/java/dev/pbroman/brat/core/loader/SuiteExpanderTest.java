/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuiteExpanderTest {

    private static final String ORIGIN = "file:/work/api/users.brat.yaml";
    private static final String TEMPLATE_ORIGIN = "file:/work/api/templates/temp-user.brat-template.yaml";
    private static final Set<String> PROTOCOLS = Set.of("http");

    private static final String TEMP_USER = """
            requests:
              - name: create user
                requestDefinition:
                  url: http://x/users
            """;

    private static final String SUITE = """
            name: users
            defaults:
              http:
                headers:
                  Accept: application/json
            requests:
              - template: temp-user
            """;

    @Test
    void expand_expandsTemplatesThenAppliesDefaultsToWhatTheyGive() {
        // when
        var result = SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", TEMP_USER), IncludeSource.NONE, PROTOCOLS);

        // then
        assertThat(result.root())
                .isEqualTo(Map.of(
                        "name",
                        "users",
                        "requests",
                        List.of(Map.of(
                                "name",
                                "create user",
                                "requestDefinition",
                                Map.of("headers", Map.of("Accept", "application/json"), "url", "http://x/users")))));
    }

    @Test
    void expand_placesEveryValueWhereItWasWritten() {
        // when
        var result = SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", TEMP_USER), IncludeSource.NONE, PROTOCOLS);

        // then - the template's url in its file, the inherited header in the suite's defaults
        var call = new SourcePosition(7, 5);
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(4, 7).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
        assertThat(result.positions().at("/requests/0/requestDefinition/headers/Accept"))
                .hasValue(new SourcePosition(5, 7)
                        .via(
                                SuiteDefaults.INHERITED_BY,
                                new SourcePosition(2, 5).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call)));
    }

    @Test
    void expand_leavesWhatBindingAndTheChecksRejectInTheTree() {
        // given - an unknown key, and two requests of one name
        var yaml = """
                name: users
                requests:
                  - name: twin
                    requestDefnition:
                      url: http://x
                  - name: twin
                """;

        // when
        var result = SuiteExpander.expand(yaml, ORIGIN, TemplateSource.NONE, IncludeSource.NONE, PROTOCOLS);

        // then
        assertThat(result.root())
                .isEqualTo(YamlComposer.compose(yaml, YamlLimits.SUITE).root());
    }

    @Test
    void expand_passesTheExpandersWarningsToTheConsumer() {
        // given
        var warnings = new ArrayList<String>();

        // when
        SuiteExpander.expand(
                "name: \"{{users}}\"\n", ORIGIN, TemplateSource.NONE, IncludeSource.NONE, PROTOCOLS, warnings::add);

        // then
        assertThat(warnings)
                .singleElement()
                .satisfies(warning ->
                        assertThat(warning).startsWith(ORIGIN + ": ").contains("'{{users}}' is sent as written"));
    }

    @Test
    void expand_rejectsWhatTheComposerRejectsWithinTheSuitesLimits() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand("", ORIGIN, TemplateSource.NONE, IncludeSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("The suite document is empty");
    }

    @Test
    void expand_rejectsADocumentThatIsNotAMapping() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "- name: users\n", ORIGIN, TemplateSource.NONE, IncludeSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("A suite document must be a mapping");
    }

    @Test
    void expand_rejectsWhatTheTemplateExpanderRejects() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\nrequests:\n  - template: temp-user\n",
                        ORIGIN,
                        TemplateSource.NONE,
                        IncludeSource.NONE,
                        PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("without a template source");
    }

    @Test
    void expand_rejectsWhatApplyingDefaultsRejects() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndefaults:\n  ftp: {}\n",
                        ORIGIN,
                        TemplateSource.NONE,
                        IncludeSource.NONE,
                        PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'ftp' under 'defaults' is not a protocol this loader knows");
    }

    @Test
    void expand_rejectsARemoveNoMergeConsumedAtIt() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndescription: !remove\n",
                        ORIGIN,
                        TemplateSource.NONE,
                        IncludeSource.NONE,
                        PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'!remove' found nothing to remove")
                .hasMessageEndingWith("at line 2, column 1");
    }

    @Test
    void expand_rejectsAnUnquotedPlaceholderLeftInTheSuiteAtIt() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndescription: {{text}}\n",
                        ORIGIN,
                        TemplateSource.NONE,
                        IncludeSource.NONE,
                        PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("this file is not a template")
                .hasMessageEndingWith("at line 2, column 1");
    }

    /**
     * A source holding one template, at {@link #TEMPLATE_ORIGIN}.
     *
     * @param name its name
     * @param content its document
     * @return the source
     */
    private static TemplateSource only(String name, String content) {
        return asked ->
                asked.equals(name) ? Optional.of(new SourceDocument(content, TEMPLATE_ORIGIN)) : Optional.empty();
    }

    private static final String USER_ORIGIN = "file:/work/api/templates/user.json";

    @Test
    void expand_readsWhatATemplateIncludesRelativeToTheTemplate() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                      body:
                        json: !include user.json
                """;
        var askedFrom = new ArrayList<String>();
        IncludeSource includes = (path, from) -> {
            askedFrom.add(from);
            return new SourceDocument("{\n  \"name\": \"{{user}}\",\n  \"role\": \"admin\"}", USER_ORIGIN);
        };
        var suite = "name: users\nrequests:\n  - template: temp-user\n    args:\n      user: alice\n";

        // when
        var result = SuiteExpander.expand(suite, ORIGIN, only("temp-user", template), includes, PROTOCOLS);

        // then - its placeholders are the template's, and its position tells the whole way
        assertThat(askedFrom).containsExactly(TEMPLATE_ORIGIN);
        assertThat(YamlTreeUtils.first(result.root(), "alice"::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/requests/0/requestDefinition/body/json/name");
        assertThat(result.positions().at("/requests/0/requestDefinition/body/json/role"))
                .contains(new SourcePosition(3, 3)
                        .inFile(USER_ORIGIN)
                        .via(YamlComposer.INCLUDED, new SourcePosition(8, 15).inFile(TEMPLATE_ORIGIN))
                        .via(TemplateExpander.USED, new SourcePosition(3, 5)));
    }

    @Test
    void expand_passesAnIncludedFileToATemplateAsAnArg() {
        // given
        var template = """
                args:
                  expected:
                assertions:
                  - a: "${response.json.$}"
                    func: isEqualTo
                    b: "{{expected}}"
                """;
        var suite = """
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: matches
                          args:
                            expected: !include user.json
                """;

        // when
        var result = SuiteExpander.expand(
                suite,
                ORIGIN,
                only("matches", template),
                (path, from) -> new SourceDocument("{\"name\": \"Jane\"}", USER_ORIGIN),
                PROTOCOLS);

        // then
        assertThat(YamlTreeUtils.first(result.root(), Map.of("name", "Jane")::equals))
                .map(YamlTreeUtils.Match::pointer)
                .contains("/requests/0/responseActions/assertions/0/b");
    }

    @Test
    void expand_namesATemplatesIncludedFileThatCannotBeRead() {
        // given
        var template = "requests:\n  - name: a\n    requestDefinition: !include gone.json\n";
        IncludeSource includes = (path, from) -> {
            throw new BratException("nothing at file:/gone.json");
        };

        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", template), includes, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": ")
                .hasMessageContaining("'gone.json'")
                .hasMessageContaining("nothing at file:/gone.json")
                .hasMessageContaining("used at");
    }

    @Test
    void expand_placesAPlaceholderNoArgDeclaresInTheIncludedFile() {
        // given
        var template = "requests:\n  - name: a\n    requestDefinition: !include request.yaml\n";
        IncludeSource includes = (path, from) -> new SourceDocument("method: GET\nurl: \"{{uri}}\"\n", USER_ORIGIN);

        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", template), includes, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(USER_ORIGIN + ": ")
                .hasMessageContaining("uri")
                .hasMessageContaining("line 2, column 1, included at " + TEMPLATE_ORIGIN + " line 3, column 24");
    }

    @Test
    void expand_leadsWithTheTemplateWhenAFileItIncludesIsRefused() {
        // given
        var template = "requests:\n  - name: a\n    requestDefinition: !include user.json\n";
        IncludeSource includes = (path, from) -> new SourceDocument("!thing 1", USER_ORIGIN);

        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(SUITE, ORIGIN, only("temp-user", template), includes, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": Cannot include 'user.json' at line 3, column 24: "
                        + USER_ORIGIN + ": The tag '!thing' at line 1, column 1")
                .hasMessageContaining("used at");
    }

    @Test
    void expand_rejectsAPatternWhereNoneMayStand() {
        // when / then
        assertThatThrownBy(() -> SuiteExpander.expand(
                        "name: users\ndescription: !any\n", ORIGIN, TemplateSource.NONE, IncludeSource.NONE, PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(ORIGIN + ": ")
                .hasMessageContaining("'!any'")
                .hasMessageEndingWith("at line 2, column 1");
    }

    @Test
    void expand_checksPatternsAfterTemplatesAreExpanded() {
        // given - the pattern is written in the call's args, and lands under a func that takes none
        var template = """
                args:
                  expect:
                requests:
                  - name: read
                    skipCondition: { func: "%s", b: "{{expect}}" }
                """;
        var suite = "name: users\nrequests:\n  - template: temp-user\n    args: { expect: !is uuid }\n";

        // when / then
        assertThatCode(() -> SuiteExpander.expand(
                        suite,
                        ORIGIN,
                        only("temp-user", template.formatted("matchesShape")),
                        IncludeSource.NONE,
                        PROTOCOLS))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> SuiteExpander.expand(
                        suite,
                        ORIGIN,
                        only("temp-user", template.formatted("isEqualTo")),
                        IncludeSource.NONE,
                        PROTOCOLS))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!is'")
                .hasMessageContaining("line 4, column ");
    }

    // ---------- short assertions ----------

    private static final String CREATED = """
            args:
              status: 201
            assertions:
              - ${response.statusCode}: "{{status}}"
            """;

    private static final String ASSERTIONS = "/requests/0/responseActions/assertions";

    private static YamlDocument withCall(String template, String call) {
        var suite = """
                name: users
                requests:
                  - name: create
                    responseActions:
                      assertions:
                        - template: temp-user
                %s
                """.formatted(call.indent(10));
        return SuiteExpander.expand(suite, ORIGIN, only("temp-user", template), IncludeSource.NONE, PROTOCOLS);
    }

    private static Object assertionsOf(YamlDocument document) {
        var request = (Map<?, ?>) ((List<?>) ((Map<?, ?>) document.root()).get("requests")).getFirst();
        return ((Map<?, ?>) request.get("responseActions")).get("assertions");
    }

    private static Map<String, Object> status(Object expected) {
        return Map.of("a", "${response.statusCode}", "func", "matchesShape", "b", expected);
    }

    @Test
    void expand_rewritesAShortAssertionOfATemplateAndPlacesItThere() {
        // when
        var result = withCall("assertions:\n  - ${response.statusCode}: 201\n", "");

        // then
        assertThat(assertionsOf(result)).isEqualTo(List.of(status(new BigDecimal("201"))));
        assertThat(result.positions().at(ASSERTIONS + "/0/a"))
                .hasValue(new SourcePosition(2, 5)
                        .inFile(TEMPLATE_ORIGIN)
                        .via(TemplateExpander.USED, new SourcePosition(6, 11)));
    }

    @Test
    void expand_rewritesAShortAssertionWithAPlaceholderInItsKey() {
        // given
        var template = "args:\n  field:\nassertions:\n  - ${response.json.$.{{field}}}: 201\n";

        // when / then
        assertThat(assertionsOf(withCall(template, "args:\n  field: code")))
                .isEqualTo(List.of(
                        Map.of("a", "${response.json.$.code}", "func", "matchesShape", "b", new BigDecimal("201"))));
    }

    @Test
    void expand_mergesOtherKeysOfACallIntoAShortAssertion() {
        // when / then
        assertThat(assertionsOf(withCall(CREATED, "severity: WARN")))
                .isEqualTo(List.of(Map.of(
                        "a",
                        "${response.statusCode}",
                        "func",
                        "matchesShape",
                        "b",
                        new BigDecimal("201"),
                        "severity",
                        "WARN")));
    }

    @Test
    void expand_overridesAShortAssertionsValueByRepeatingItsKey() {
        // when / then
        assertThat(assertionsOf(withCall(CREATED, "${response.statusCode}: 204")))
                .isEqualTo(List.of(status(new BigDecimal("204"))));
    }

    @Test
    void expand_rejectsOverridingAShortAssertionWithB() {
        // when / then
        assertThatThrownBy(() -> withCall("assertions:\n  - ${response.statusCode}: 201\n", "b: 204"))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": ")
                .hasMessageContaining("'${response.statusCode}'")
                .hasMessageContaining("'b'")
                .hasMessageContaining("line 2, column 5, used at " + ORIGIN + " line 6, column 11");
    }

    @Test
    void expand_rewritesShortAssertionsOfACaseAndOfAnIncludedFile() {
        // given
        var suite = """
                name: users
                requests:
                  - name: create
                    cases:
                      - name: created
                        responseActions:
                          assertions: !include checks.yaml
                """;

        // when
        var result = SuiteExpander.expand(
                suite,
                ORIGIN,
                TemplateSource.NONE,
                (path, from) -> new SourceDocument("- ${response.statusCode}: 201\n", USER_ORIGIN),
                PROTOCOLS);

        // then
        assertThat(assertionsOf(result)).isEqualTo(List.of(status(new BigDecimal("201"))));
    }

    @Test
    void expand_checksThePatternsOfAShortAssertionWhereTheyWereWritten() {
        // when / then
        assertThatThrownBy(() -> withCall("assertions:\n  - ${response.json.$}:\n      id: !each []\n", ""))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": ")
                .hasMessageContaining("'!each'")
                .hasMessageContaining("line 3, column 7");
    }
}
