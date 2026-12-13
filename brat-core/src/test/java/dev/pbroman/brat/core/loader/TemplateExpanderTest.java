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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateExpanderTest {

    private static final String SUITE_ORIGIN = "file:/work/api/users.brat.yaml";
    private static final String TEMPLATE_ORIGIN = "file:/work/api/templates/temp-user.brat-template.yaml";

    private static final String TEMP_USER = """
            requests:
              - name: create user
              - name: delete user
            """;

    private static final String CALLS_TEMP_USER = """
            name: users
            requests:
              - template: temp-user
            """;

    // ---------- splicing ----------

    @Test
    void expand_splicesTheTemplatesRequestsWhereTheCallWasInOrder() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: before
                  - template: temp-user
                  - name: after
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        assertThat(namesOf(result.root(), "/requests"))
                .containsExactly("before", "create user", "delete user", "after");
    }

    @Test
    void expand_splicesIntoTheRequestsOfASubSuiteAtAnyDepth() {
        // given
        var document = YamlComposer.compose("""
                name: users
                subSuites:
                  - name: outer
                    subSuites:
                      - name: inner
                        requests:
                          - template: temp-user
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        assertThat(namesOf(result.root(), "/subSuites/0/subSuites/0/requests"))
                .containsExactly("create user", "delete user");
    }

    @Test
    void expand_removesACallToATemplateWhoseListIsEmpty() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: before
                  - template: nothing
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("nothing", "requests: []\n")), SUITE_ORIGIN);

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("before");
    }

    @Test
    void expand_givesEachCallItsOwnCopy() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: one
                  - template: one
                """, YamlLimits.SUITE);
        var one = """
                requests:
                  - name: create user
                    responseActions:
                      assertions:
                        - a: "${response.statusCode}"
                          func: isEqualTo
                          b: 201
                """;

        // when
        var result = TemplateExpander.expand(document, source(Map.of("one", one)), SUITE_ORIGIN);

        // then - nothing shared, down to the list inside each request
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0)).isEqualTo(requests.get(1)).isNotSameAs(requests.get(1));
        assertThat(assertionsOf(requests.get(0))).isNotSameAs(assertionsOf(requests.get(1)));
    }

    @Test
    void expand_asksTheSourceForEachNameOnceHoweverManyCallsUseIt() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: temp-user
                  - template: temp-user
                subSuites:
                  - name: again
                    requests:
                      - template: temp-user
                """, YamlLimits.SUITE);
        var asked = new HashMap<String, Integer>();
        TemplateSource counting = name -> {
            asked.merge(name, 1, Integer::sum);
            return Optional.of(new TemplateDocument(TEMP_USER, TEMPLATE_ORIGIN));
        };

        // when
        TemplateExpander.expand(document, counting, SUITE_ORIGIN);

        // then
        assertThat(asked).containsExactly(Map.entry("temp-user", 1));
    }

    @Test
    void expand_returnsADocumentWithNoCallAsItIs() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: create user
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN);

        // then
        assertThat(result).isSameAs(document);
    }

    @Test
    void expand_leavesTheDocumentItIsGivenUnchanged() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        var before = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);

        // when
        TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        assertThat(document.root()).isEqualTo(before.root());
        assertThat(document.positions().asMap()).isEqualTo(before.positions().asMap());
    }

    @Test
    void expand_leavesATemplateKeyOutsideARequestsListForBinding() {
        // given - binding rejects it as an unknown key
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: create user
                    responseActions:
                      assertions:
                        - template: problem-json
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN);

        // then
        assertThat(result.root()).isEqualTo(document.root());
    }

    // ---------- positions ----------

    @Test
    void expand_placesATemplatesValuesInItsFileUsedAtTheCall() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        var call = new SourcePosition(3, 5);
        assertThat(result.positions().at("/requests/1/name"))
                .hasValue(new SourcePosition(3, 5).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
        assertThat(result.positions().at("/requests/0"))
                .hasValue(new SourcePosition(2, 5).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
    }

    @Test
    void expand_placesTheSuitesOwnValuesAtTheirNewPointers() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: temp-user
                  - name: after
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        assertThat(result.positions().at("/requests/2/name")).hasValue(new SourcePosition(4, 5));
        assertThat(result.positions().at("/name")).hasValue(new SourcePosition(1, 1));
    }

    @Test
    void expand_keepsThePositionsOfAListWithoutACallBesideOneWithACall() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: temp-user
                subSuites:
                  - name: plain
                    requests:
                      - name: untouched
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        assertThat(result.positions().at("/subSuites/0/requests/0/name")).hasValue(new SourcePosition(7, 9));
        assertThat(result.positions().at("/subSuites/0/requests/0"))
                .isEqualTo(document.positions().at("/subSuites/0/requests/0"));
    }

    @Test
    void expand_leavesValuesOfTheWrongShapeForBinding() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - not a request
                  - template: temp-user
                subSuites:
                  - not a suite
                  - name: listless
                    requests: not a list
                  - name: nested
                    subSuites: not a list
                """, YamlLimits.SUITE);

        // when
        var result = TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN);

        // then
        var root = (Map<?, ?>) result.root();
        assertThat((List<?>) root.get("requests")).first().isEqualTo("not a request");
        assertThat(root.get("subSuites")).isEqualTo(((Map<?, ?>) document.root()).get("subSuites"));
    }

    // ---------- the call ----------

    @Test
    void expand_rejectsATemplateValueThatIsNotAString() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template:
                      name: temp-user
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'template'")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "acme//problem",
                "/problem",
                "problem/",
                "./problem",
                "acme/../problem",
                "acme\\problem",
                "file:problem",
                "''"
            })
    void expand_rejectsANameThatIsNotValidBeforeLookingItUp(String name) {
        // given
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: " + name + "\n", YamlLimits.SUITE);
        TemplateSource failing = asked -> {
            throw new AssertionError("looked up " + asked);
        };

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, failing, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("not a valid template name")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_rejectsANameWrittenWithItsExtensionSayingToDropIt() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: temp-user.brat-template.yaml
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source(Map.of()), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("without")
                .hasMessageContaining("'temp-user'");
    }

    @Test
    void expand_rejectsAKeyBesideTemplateNamingItAtTheKey() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: temp-user
                    name: renamed
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(
                        () -> TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'name'")
                .hasMessageContaining("'template'")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void expand_rejectsATemplateNotFoundListingWhereItWasLookedFor() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        var source = new TemplateSource() {
            @Override
            public Optional<TemplateDocument> find(String name) {
                return Optional.empty();
            }

            @Override
            public List<String> searched() {
                return List.of("file:/work/api/templates/", "classpath:brat/templates/");
            }
        };

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'temp-user'")
                .hasMessageContaining("file:/work/api/templates/, classpath:brat/templates/")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_listsNothingForASourceThatSaysNotWhereItSearches() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        TemplateSource nowhere = name -> Optional.empty();

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, nowhere, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessage(SUITE_ORIGIN + ": No template 'temp-user' at line 3, column 5");
    }

    @Test
    void expand_saysADocumentLoadedWithoutASourceHasNoTemplates() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'temp-user'")
                .hasMessageContaining("without a template source");
    }

    @Test
    void expand_rejectsATemplateOfAnotherKindNamingItAndTheList() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: problem-json
                """, YamlLimits.SUITE);
        var problemJson = """
                assertions:
                  - func: equals
                """;

        // then
        assertThatThrownBy(() ->
                        TemplateExpander.expand(document, source(Map.of("problem-json", problemJson)), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'problem-json' holds assertions, used in a requests list")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_letsWhatTheSourceThrowsPropagate() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        TemplateSource ambiguous = name -> {
            throw new BratException("both files");
        };

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, ambiguous, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessage("both files");
    }

    // ---------- the template document ----------

    @Test
    void expand_rejectsATemplateThatIsNotValidYamlInItsOwnWordsUsedAtTheCall() {
        // then
        assertTemplateRejected("requests: [\n", "The template document is not valid YAML");
    }

    @Test
    void expand_rejectsAnEmptyTemplate() {
        // then
        assertTemplateRejected("", "The template document is empty");
    }

    @Test
    void expand_rejectsATemplateThatIsNotAMapping() {
        // then
        assertTemplateRejected("- name: create user\n", "A template document must be a mapping");
    }

    @Test
    void expand_rejectsAnUnknownKeyInATemplateListingTheKeysItMayHold() {
        // then
        assertTemplateRejected(
                TEMP_USER + "name: temp-user\n", "'name'", "args", "requests", "assertions", "cases", "subSuites");
    }

    @Test
    void expand_rejectsATemplateHoldingNoKind() {
        // then
        assertTemplateRejected("args:\n  user:\n", "requests, assertions, cases, subSuites");
    }

    @Test
    void expand_rejectsATemplateHoldingTwoKindsNamingThem() {
        // then
        assertTemplateRejected(TEMP_USER + "assertions: []\n", "requests", "assertions");
    }

    @Test
    void expand_rejectsATemplateWhoseRequestsAreNotAList() {
        // then
        assertTemplateRejected("requests:\n  name: create user\n", "'requests'", "list");
    }

    @Test
    void expand_rejectsATemplateCallInsideATemplate() {
        // then
        assertTemplateRejected("requests:\n  - template: other\n", "'template'");
    }

    // ---------- args and substitution ----------

    @Test
    void expand_replacesAWholeValuePlaceholderWithTheArgsValueAndType() {
        // given
        var template = """
                args:
                  body:
                  count:
                  flag:
                requests:
                  - name: create
                    body: "{{body}}"
                    count: "{{count}}"
                    flag: "{{ flag }}"
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      body:
                        name: alice
                      count: 3
                      flag: true
                """;

        // when
        var request = firstRequest(expand(suite, template));

        // then
        assertThat(request)
                .containsEntry("body", Map.of("name", "alice"))
                .containsEntry("count", new BigDecimal("3"))
                .containsEntry("flag", true);
    }

    @Test
    void expand_replacesAPlaceholderInsideTextWithTheValueAsText() {
        // given
        var template = """
                args:
                  user:
                  price:
                  flag:
                requests:
                  - name: "{{user}} pays {{price}}, {{flag}}"
                    url: ${vars.{{user}}Id}
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: alice
                      price: 9.90
                      flag: false
                """;

        // when
        var request = firstRequest(expand(suite, template));

        // then
        assertThat(request).containsEntry("name", "alice pays 9.90, false").containsEntry("url", "${vars.aliceId}");
    }

    @Test
    void expand_insertsANumberWrittenWithAnExponentInPlainNotation() {
        // given
        var template = """
                args:
                  size:
                requests:
                  - name: "page of {{size}}"
                """;

        // when
        var request = firstRequest(expand(callWith("size: 1e3"), template));

        // then
        assertThat(request).containsEntry("name", "page of 1000");
    }

    @Test
    void expand_replacesAPlaceholderInAKeyAsText() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: create
                    setVars:
                      "{{user}}Id": "${response.json.$.id}"
                      "{{user}}": x
                """;

        // when
        var request = firstRequest(expand(callWith("user: alice"), template));

        // then
        assertThat(request.get("setVars")).isEqualTo(Map.of("aliceId", "${response.json.$.id}", "alice", "x"));
    }

    @Test
    void expand_takesTheDefaultOfAnArgTheCallLeavesOut() {
        // given
        var template = """
                args:
                  phase: setup
                  label: ""
                requests:
                  - name: create
                    phase: "{{phase}}"
                    label: "{{label}}"
                """;

        // when
        var request = firstRequest(expand(CALLS_TEMP_USER, template));

        // then
        assertThat(request).containsEntry("phase", "setup").containsEntry("label", "");
    }

    @Test
    void expand_substitutesADefaultsPlaceholdersFromTheRequiredArgs() {
        // given
        var template = """
                args:
                  user:
                  username: "{{user}}-x"
                  person:
                    name: "{{user}}"
                requests:
                  - name: "{{username}}"
                    person: "{{person}}"
                """;

        // when
        var request = firstRequest(expand(callWith("user: alice"), template));

        // then
        assertThat(request).containsEntry("name", "alice-x").containsEntry("person", Map.of("name", "alice"));
    }

    @Test
    void expand_givesNullForAnArgTheCallSetsToNull() {
        // given
        var template = """
                args:
                  username: bob
                requests:
                  - name: create
                    username: "{{username}}"
                """;

        // when
        var request = firstRequest(expand(callWith("username: null"), template));

        // then
        assertThat(request).containsEntry("username", null);
    }

    @Test
    void expand_insertsAPlaceholderInAnArgsValueAsWritten() {
        // given
        var template = """
                args:
                  user:
                  other:
                requests:
                  - name: "{{user}} and {{other}}"
                    whole: "{{user}}"
                """;

        // when
        var request = firstRequest(expand(callWith("user: \"{{other}}\"\n      other: no"), template));

        // then
        assertThat(request).containsEntry("name", "{{other}} and no").containsEntry("whole", "{{other}}");
    }

    @Test
    void expand_substitutesEachCallApart() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: create {{user}}
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: alice
                  - template: temp-user
                    args:
                      user: bob
                """;

        // when
        var result = expand(suite, template);

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("create alice", "create bob");
    }

    @Test
    void expand_givesEachWholeValueItsOwnCopy() {
        // given
        var template = """
                args:
                  body:
                requests:
                  - name: one
                    body: "{{body}}"
                  - name: two
                    body: "{{body}}"
                """;

        // when
        var requests = (List<?>)
                ((Map<?, ?>) expand(callWith("body:\n        a: 1"), template).root()).get("requests");

        // then
        var one = ((Map<?, ?>) requests.get(0)).get("body");
        var two = ((Map<?, ?>) requests.get(1)).get("body");
        assertThat(one).isEqualTo(two).isNotSameAs(two);
    }

    @Test
    void expand_givesEachWholeListValueItsOwnCopy() {
        // given
        var template = """
                args:
                  tags:
                requests:
                  - name: one
                    tags: "{{tags}}"
                  - name: two
                    tags: "{{tags}}"
                """;

        // when
        var requests = (List<?>)
                ((Map<?, ?>) expand(callWith("tags: [a, b]"), template).root()).get("requests");

        // then
        var one = ((Map<?, ?>) requests.get(0)).get("tags");
        var two = ((Map<?, ?>) requests.get(1)).get("tags");
        assertThat(one).isEqualTo(List.of("a", "b")).isEqualTo(two).isNotSameAs(two);
    }

    // ---------- positions of substituted values ----------

    @Test
    void expand_placesAWholeValueTheCallGivesWhereTheCallerWroteIt() {
        // given
        var template = """
                args:
                  body:
                requests:
                  - name: create
                    body: "{{body}}"
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      body:
                        name: alice
                """;

        // when
        var result = expand(suite, template);

        // then
        assertThat(result.positions().at("/requests/0/body")).hasValue(new SourcePosition(5, 7));
        assertThat(result.positions().at("/requests/0/body/name")).hasValue(new SourcePosition(6, 9));
    }

    @Test
    void expand_placesAWholeValueByItsOwnArgOnlyWhenAnotherArgsNameExtendsIt() {
        // given
        var template = """
                args:
                  body:
                  body-x:
                requests:
                  - name: create
                    body: "{{body}}"
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      body:
                        name: alice
                      body-x:
                        age: 30
                """;

        // when
        var result = expand(suite, template);

        // then - nothing of 'body-x' is placed under the body
        assertThat(result.positions().asMap())
                .containsEntry("/requests/0/body/name", new SourcePosition(6, 9))
                .doesNotContainKey("/requests/0/body-x/age")
                .doesNotContainKey("/requests/0/body/age");
    }

    @Test
    void expand_placesAWholeValueFromADefaultInTheTemplateUsedAtTheCall() {
        // given
        var template = """
                args:
                  phase: setup
                requests:
                  - name: create
                    phase: "{{phase}}"
                """;

        // when
        var result = expand(CALLS_TEMP_USER, template);

        // then
        assertThat(result.positions().at("/requests/0/phase"))
                .hasValue(new SourcePosition(2, 3)
                        .inFile(TEMPLATE_ORIGIN)
                        .via(TemplateExpander.USED, new SourcePosition(3, 5)));
    }

    @Test
    void expand_placesARenamedKeyAndTextWithAPlaceholderWhereTheTemplateWroteThem() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: create {{user}}
                    setVars:
                      "{{user}}Id": x
                """;

        // when
        var result = expand(callWith("user: alice"), template);

        // then
        var call = new SourcePosition(3, 5);
        assertThat(result.positions().at("/requests/0/setVars/aliceId"))
                .hasValue(new SourcePosition(6, 7).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
        assertThat(result.positions().at("/requests/0/name"))
                .hasValue(new SourcePosition(4, 5).inFile(TEMPLATE_ORIGIN).via(TemplateExpander.USED, call));
    }

    // ---------- warnings ----------

    @Test
    void expand_warnsAboutEachStringOfTheSuiteHoldingAPlaceholderEvenWithoutACall() {
        // given
        var document = YamlComposer.compose("""
                name: users {{x}}
                requests:
                  - name: read
                    headers:
                      "{{}}": v
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        var result = TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN, warnings::add);

        // then
        assertThat(result).isSameAs(document);
        assertThat(warnings).hasSize(2);
        assertThat(warnings.get(0))
                .startsWith(SUITE_ORIGIN + ": ")
                .contains("'{{x}}'", "sent as written")
                .endsWith("at line 1, column 1");
        assertThat(warnings.get(1)).contains("'{{}}'").endsWith("at line 5, column 7");
    }

    @Test
    void expand_warnsAboutAPlaceholderInTheCallsArgsWhichIsSentAsWritten() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: "{{user}}"
                """;
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                YamlComposer.compose(callWith("user: \"{{other}}\""), YamlLimits.SUITE),
                source(Map.of("temp-user", template)),
                SUITE_ORIGIN,
                warnings::add);

        // then
        assertThat(warnings).singleElement().asString().contains("'{{other}}'").endsWith("at line 5, column 7");
    }

    @Test
    void expand_warnsOncePerTemplateAboutAnArgNothingUses() {
        // given
        var template = """
                args:
                  user:
                  unused: x
                  used:
                  derived: "{{used}}"
                requests:
                  - name: "{{user}} {{derived}}"
                """;
        var suite = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: alice
                      used: a
                  - template: temp-user
                    args:
                      user: bob
                      used: b
                """;
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                YamlComposer.compose(suite, YamlLimits.SUITE),
                source(Map.of("temp-user", template)),
                SUITE_ORIGIN,
                warnings::add);

        // then
        assertThat(warnings).singleElement().asString().contains("'unused'", "temp-user");
    }

    @Test
    void expand_warnsAboutAFunctionArgSubstitutedInSeveralPlaces() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: create {{user}}
                    body: "{{user}}"
                  - name: delete {{user}}
                """;
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                YamlComposer.compose(callWith("user: \"${__uuid}\""), YamlLimits.SUITE),
                source(Map.of("temp-user", template)),
                SUITE_ORIGIN,
                warnings::add);

        // then
        assertThat(warnings).singleElement().asString().contains("'user'", "3", "setVars");
    }

    @Test
    void expand_warnsAboutAFunctionDefaultSubstitutedInSeveralPlacesPlacingItInTheTemplate() {
        // given
        var template = """
                args:
                  id: "${__uuid}"
                requests:
                  - name: create {{id}}
                  - name: delete {{id}}
                """;
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE),
                source(Map.of("temp-user", template)),
                SUITE_ORIGIN,
                warnings::add);

        // then
        assertThat(warnings)
                .singleElement()
                .asString()
                .startsWith(TEMPLATE_ORIGIN + ": ")
                .contains("'id'", "2")
                .endsWith("used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_doesNotWarnAboutAFunctionArgUsedOnceOrAPlainArgUsedTwice() {
        // given
        var template = """
                args:
                  user:
                  id:
                requests:
                  - name: create {{user}}
                    body: "{{id}}"
                  - name: delete {{user}}
                """;
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                YamlComposer.compose(callWith("user: alice\n      id: \"${__uuid}\""), YamlLimits.SUITE),
                source(Map.of("temp-user", template)),
                SUITE_ORIGIN,
                warnings::add);

        // then
        assertThat(warnings).isEmpty();
    }

    // ---------- the call's args ----------

    @Test
    void expand_rejectsArgsThatAreNotAMappingAtThem() {
        // then
        assertCallRejected("args: alice", "args:\n  user:\nrequests: []\n", "at line 4, column 5", "'args'");
    }

    @Test
    void expand_rejectsAnArgTheTemplateDoesNotDeclareNamingItAndThoseItDoes() {
        // then
        assertCallRejected(
                "args:\n      user: alice\n      usr: bob",
                "args:\n  user:\n  role: x\nrequests: []\n",
                "at line 6, column 7",
                "'usr'",
                "user",
                "role");
    }

    @Test
    void expand_rejectsAnArgToATemplateDeclaringNone() {
        // then
        assertCallRejected("args:\n      user: alice", "requests: []\n", "at line 5, column 7", "'user'");
    }

    @Test
    void expand_rejectsMissingRequiredArgsNamingEveryOneAtTheTemplateKey() {
        // then
        assertCallRejected(
                "args:\n      other: x",
                "args:\n  user:\n  role:\n  other: y\nrequests: []\n",
                "at line 3, column 5",
                "'user'",
                "'role'");
    }

    @Test
    void expand_rejectsRemoveAsAnArgsValue() {
        // then
        assertCallRejected(
                "args:\n      user: !remove", "args:\n  user:\nrequests: []\n", "at line 5, column 7", "!remove");
    }

    // ---------- the template's args declaration ----------

    @Test
    void expand_rejectsADeclarationThatIsNotAMapping() {
        // then
        assertTemplateRejected("args:\n  - user\nrequests: []\n", "'args'", "mapping");
    }

    @Test
    void expand_rejectsAnArgNameThatIsNotAPlaceholderName() {
        // then
        assertTemplateRejected("args:\n  user name:\nrequests: []\n", "'user name'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "~", "NULL"})
    void expand_rejectsADefaultWrittenAsANullSayingToLeaveItEmpty(String written) {
        // then
        assertTemplateRejected("args:\n  user: " + written + "\nrequests: []\n", "'user'", "user:");
    }

    @Test
    void expand_rejectsRemoveAsADefault() {
        // then
        assertTemplateRejected("args:\n  user: !remove\nrequests: []\n", "'user'", "!remove");
    }

    @Test
    void expand_rejectsADefaultNamingAnArgWithADefault() {
        // then
        assertTemplateRejected(
                "args:\n  user: alice\n  username: \"{{user}}\"\nrequests: []\n", "'username'", "{{user}}");
    }

    @Test
    void expand_rejectsAnUnquotedPlaceholderInADefault() {
        // then
        assertTemplateRejected("args:\n  user:\n  status: {{user}}\nrequests: []\n", "\"{{user}}\"", "quoted");
    }

    @Test
    void expand_rejectsAPlaceholderNamingNothingInADefault() {
        // then
        assertTemplateRejected("args:\n  username: \"{{1x}}\"\nrequests: []\n", "'{{1x}}'");
    }

    @Test
    void expand_rejectsADefaultNamingNoDeclaredArg() {
        // then
        assertTemplateRejected("args:\n  username: \"{{user}}\"\nrequests: []\n", "{{user}}");
    }

    // ---------- the template's list ----------

    @Test
    void expand_rejectsAnUnquotedPlaceholderInTheTemplateSayingItMustBeQuoted() {
        // then
        assertTemplateRejected(
                "args:\n  status: 200\nrequests:\n  - name: x\n    b: {{status}}\n", "\"{{status}}\"", "quoted");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "1x"})
    void expand_rejectsAPlaceholderNamingNothingShowingIt(String content) {
        // then
        assertTemplateRejected("requests:\n  - name: \"x {{" + content + "}}\"\n", "'{{" + content + "}}'");
    }

    @Test
    void expand_rejectsAPlaceholderNamingNoDeclaredArg() {
        // then
        assertTemplateRejected("args:\n  user: a\nrequests:\n  - name: \"{{usr}}\"\n", "'{{usr}}'");
    }

    @Test
    void expand_rejectsAPlaceholderInAKeyNamingNoDeclaredArg() {
        // then
        assertTemplateRejected("requests:\n  - setVars:\n      \"{{usr}}Id\": x\n", "'{{usr}}'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "${args.user}",
                "${user}",
                "${user:-x}",
                "${__upper(${user})}",
                "${__f(${vars.a}, ${args.user})}",
                "x ${vars.a} and ${user}"
            })
    void expand_rejectsAnArgWrittenAsATokenSayingHowArgsAreWritten(String token) {
        // then
        assertTemplateRejected("args:\n  user: a\nrequests:\n  - name: \"" + token + "\"\n", "'user'", "{{user}}");
    }

    @Test
    void expand_acceptsANamespacedTokenOrOneNamingNoArgInATemplate() {
        // given
        var template = """
                args:
                  user: a
                requests:
                  - name: "{{user}} ${vars.user} ${env.user} ${other}"
                """;

        // when
        var request = firstRequest(expand(CALLS_TEMP_USER, template));

        // then
        assertThat(request).containsEntry("name", "a ${vars.user} ${env.user} ${other}");
    }

    // ---------- substitution, per call ----------

    @ParameterizedTest
    @ValueSource(strings = {"\n        a: 1", " [1, 2]", " null"})
    void expand_rejectsAMappingListOrNullInsideTextNamingTheArg(String value) {
        // then
        assertCallRejectedInTemplate(
                "args:\n      user:" + value, "args:\n  user:\nrequests:\n  - name: create {{user}}\n", "'user'");
    }

    @Test
    void expand_rejectsAMappingInAKeyNamingTheArg() {
        // then
        assertCallRejectedInTemplate(
                "args:\n      user:\n        a: 1",
                "args:\n  user:\nrequests:\n  - setVars:\n      \"{{user}}\": x\n",
                "'user'");
    }

    @Test
    void expand_rejectsATokenLandingInAKeySayingALabelMustBePlainText() {
        // then
        assertCallRejectedInTemplate(
                "args:\n      user: \"${vars.name}\"",
                "args:\n  user:\nrequests:\n  - setVars:\n      \"{{user}}Id\": x\n",
                "'user'",
                "plain text");
    }

    @Test
    void expand_rejectsATokenLandingInsideATokenSayingALabelMustBePlainText() {
        // then
        assertCallRejectedInTemplate(
                "args:\n      user: \"${__uuid}\"",
                "args:\n  user:\nrequests:\n  - name: \"${vars.{{user}}Id}\"\n",
                "'user'",
                "plain text");
    }

    @Test
    void expand_acceptsATokenInsideTextOutsideAToken() {
        // given
        var template = "args:\n  user:\nrequests:\n  - name: \"create {{user}}\"\n";

        // when
        var request = firstRequest(expand(callWith("user: \"${vars.name}\""), template));

        // then
        assertThat(request).containsEntry("name", "create ${vars.name}");
    }

    @Test
    void expand_rejectsTwoKeysTheSameOnceSubstitutedNamingBoth() {
        // then
        assertCallRejectedInTemplate(
                "args:\n      a: x\n      b: x",
                "args:\n  a:\n  b:\nrequests:\n  - setVars:\n      \"{{a}}Id\": 1\n      \"{{b}}Id\": 2\n",
                "'{{a}}Id'",
                "'{{b}}Id'");
    }

    /**
     * The suite calling {@code temp-user} with {@code args}, written as the lines under {@code args:}.
     *
     * @param args the args' lines, the first one unindented, the others indented six spaces
     * @return the suite document
     */
    private static String callWith(String args) {
        return "name: users\nrequests:\n  - template: temp-user\n    args:\n      " + args + "\n";
    }

    /**
     * Expands {@code suite}, whose calls use {@code temp-user} holding {@code template}.
     *
     * @param suite the suite document
     * @param template the template document
     * @return the expanded document
     */
    private static YamlDocument expand(String suite, String template) {
        return TemplateExpander.expand(
                YamlComposer.compose(suite, YamlLimits.SUITE), source(Map.of("temp-user", template)), SUITE_ORIGIN);
    }

    /**
     * The first request of an expanded document.
     *
     * @param document the expanded document
     * @return its root's first request
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstRequest(YamlDocument document) {
        return (Map<String, Object>) ((List<?>) ((Map<?, ?>) document.root()).get("requests")).getFirst();
    }

    /**
     * Asserts that a call to {@code temp-user} holding {@code callLines} under {@code template: temp-user} is
     * rejected with an error in the suite, ending at {@code where} and containing each of {@code fragments}.
     *
     * @param callLines the call's lines after its {@code template} key, the first indented four spaces by
     *        this method, later ones as written
     * @param template the template document
     * @param where how the message ends
     * @param fragments what the message must contain
     */
    private static void assertCallRejected(String callLines, String template, String where, String... fragments) {
        var document = YamlComposer.compose(
                "name: users\nrequests:\n  - template: temp-user\n    " + callLines + "\n", YamlLimits.SUITE);
        var source = source(Map.of("temp-user", template));

        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContainingAll(fragments)
                .hasMessageEndingWith(where);
    }

    /**
     * Asserts that a call as {@link #assertCallRejected} builds is rejected with an error in the template,
     * used at the call, containing each of {@code fragments}.
     *
     * @param callLines the call's lines after its {@code template} key
     * @param template the template document
     * @param fragments what the message must contain
     */
    private static void assertCallRejectedInTemplate(String callLines, String template, String... fragments) {
        var document = YamlComposer.compose(
                "name: users\nrequests:\n  - template: temp-user\n    " + callLines + "\n", YamlLimits.SUITE);
        var source = source(Map.of("temp-user", template));

        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": ")
                .hasMessageContainingAll(fragments)
                .hasMessageEndingWith("used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    /**
     * Asserts that a suite calling {@code temp-user}, whose content is {@code template}, is rejected with an
     * error that names the template's file, contains each of {@code fragments}, and is used at the call.
     *
     * @param template the template document
     * @param fragments what the message must contain
     */
    private static void assertTemplateRejected(String template, String... fragments) {
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        var source = source(Map.of("temp-user", template));

        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(TEMPLATE_ORIGIN + ": ")
                .hasMessageContainingAll(fragments)
                .hasMessageEndingWith("used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    /**
     * A source holding {@code templates}, each at an origin under {@code /work/api/templates/}.
     *
     * @param templates content by name
     * @return the source
     */
    private static TemplateSource source(Map<String, String> templates) {
        var copy = new LinkedHashMap<>(templates);
        return name -> Optional.ofNullable(copy.get(name))
                .map(content ->
                        new TemplateDocument(content, "file:/work/api/templates/" + name + ".brat-template.yaml"));
    }

    /**
     * The assertions list of {@code request}.
     *
     * @param request a request of the expanded tree
     * @return its {@code responseActions.assertions}
     */
    private static Object assertionsOf(Object request) {
        return ((Map<?, ?>) ((Map<?, ?>) request).get("responseActions")).get("assertions");
    }

    /**
     * The names of the requests in the list at {@code pointer}.
     *
     * @param root the document's root
     * @param pointer the list's JSON Pointer, made of keys and indices
     * @return each request's {@code name}, in order
     */
    private static List<Object> namesOf(Object root, String pointer) {
        Object node = root;
        for (var token : pointer.substring(1).split("/")) {
            node = node instanceof List<?> list ? list.get(Integer.parseInt(token)) : ((Map<?, ?>) node).get(token);
        }
        return ((List<?>) node)
                .stream()
                        .<Object>map(request -> ((Map<?, ?>) request).get("name"))
                        .toList();
    }
}
