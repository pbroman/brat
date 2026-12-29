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
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.ShapePattern.Kind;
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
            return Optional.of(new SourceDocument(TEMP_USER, TEMPLATE_ORIGIN));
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
    void expand_leavesATemplateKeyOutsideTheListsItIsSplicedIntoForBinding() {
        // given - binding rejects each as an unknown key
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: create user
                    requestDefinition:
                      template: problem-json
                    responseActions:
                      setVars:
                        template: problem-json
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
    void expand_rejectsATemplateNotFoundListingWhereItWasLookedFor() {
        // given
        var document = YamlComposer.compose(CALLS_TEMP_USER, YamlLimits.SUITE);
        var source = new TemplateSource() {
            @Override
            public Optional<SourceDocument> find(String name) {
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
    void expand_letsAnArgSupplyLiteralBraces() {
        // given
        var template = "args:\n  user:\n  open: \"{{\"\nrequests:\n  - name: \"{{open}}firstName}} from {{user}}\"\n";

        // when
        var request = firstRequest(expand(callWith("user: alice"), template));

        // then
        assertThat(request).containsEntry("name", "{{firstName}} from alice");
    }

    @Test
    void expand_leavesAnEscapedTokenForTheRun() {
        // given
        var template = "args:\n  user:\nrequests:\n  - name: \"$${user} is {{user}}\"\n";

        // when
        var request = firstRequest(expand(callWith("user: alice"), template));

        // then
        assertThat(request).containsEntry("name", "$${user} is alice");
    }

    @Test
    void expand_acceptsATokenInsideAnEscapedOne() {
        // given
        var template = "args:\n  user:\nrequests:\n  - name: \"$${a {{user}}}\"\n";

        // when
        var request = firstRequest(expand(callWith("user: \"${vars.name}\""), template));

        // then
        assertThat(request).containsEntry("name", "$${a ${vars.name}}");
    }

    @Test
    void expand_doesNotWarnAboutAnEscapedFunctionCall() {
        // given
        var template = "args:\n  text:\nrequests:\n  - name: \"{{text}} {{text}}\"\n";
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: twice
                    args:
                      text: "$${__uuid}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(document, source(Map.of("twice", template)), SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings).isEmpty();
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

    // ---------- call-site keys ----------

    private static final String ONE = """
            requests:
              - name: create user
                requestDefinition:
                  url: http://x/users
                  method: POST
                  headers:
                    Accept: application/json
                    X-Trace: "1"
                responseActions:
                  setVars:
                    id: "${response.json.$.id}"
                  assertions:
                    - a: "${response.statusCode}"
                      func: isEqualTo
                      b: 201
                    - a: "${response.json.$.id}"
                      func: isNotBlank
            """;

    @Test
    void expand_mergesCallSiteKeysOverTheOneRequestKeyByKey() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: one
                    name: create bob
                    requestDefinition:
                      url: http://x/admins
                """, Map.of("one", ONE));

        // then - the name and the url replaced, the method and headers kept
        var request = firstRequest(result);
        assertThat(request).containsEntry("name", "create bob");
        assertThat(mapOf(request.get("requestDefinition")))
                .containsEntry("url", "http://x/admins")
                .containsEntry("method", "POST")
                .containsKey("headers");
    }

    @Test
    void expand_replacesAListAtTheCallSiteWholeAndMergesTheMapAroundIt() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: one
                    responseActions:
                      assertions:
                        - a: "${response.statusCode}"
                          func: isEqualTo
                          b: 200
                """, Map.of("one", ONE));

        // then
        var actions = (Map<?, ?>) firstRequest(result).get("responseActions");
        assertThat((List<?>) actions.get("assertions"))
                .singleElement()
                .satisfies(assertion -> assertThat(mapOf(assertion)).containsEntry("b", new BigDecimal("200")));
        assertThat(actions.get("setVars")).isEqualTo(Map.of("id", "${response.json.$.id}"));
    }

    @Test
    void expand_replacesAuthWholeWhenTheCallSiteNamesItsType() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: authed
                    auth:
                      type: bearer
                      args:
                        token: t
                """, Map.of("authed", AUTHED));

        // then - nothing of basic's args leaks into bearer
        assertThat(firstRequest(result).get("auth")).isEqualTo(Map.of("type", "bearer", "args", Map.of("token", "t")));
    }

    @Test
    void expand_mergesAuthByKeyWhenTheCallSiteNamesNoType() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: authed
                    auth:
                      args:
                        username: bob
                """, Map.of("authed", AUTHED));

        // then
        assertThat(firstRequest(result).get("auth"))
                .isEqualTo(Map.of("type", "basic", "args", Map.of("username", "bob", "password", "s3cret")));
    }

    private static final String AUTHED = """
            requests:
              - name: read user
                auth:
                  type: basic
                  args:
                    username: alice
                    password: s3cret
                skipCondition:
                  a: "${env.stage}"
                  func: isEqualTo
                  b: prod
                flowControl:
                  repeatUntil:
                    condition:
                      a: "${response.statusCode}"
                      func: isEqualTo
                      b: 200
                    maxAttempts: 5
            """;

    @Test
    void expand_replacesASkipConditionAndAPollConditionWholeWhenTheCallSiteNamesTheirFunc() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: authed
                    skipCondition:
                      a: "${env.skipReads}"
                      func: isTrue
                    flowControl:
                      repeatUntil:
                        condition:
                          a: "${response.json.$.state}"
                          func: isNotBlank
                """, Map.of("authed", AUTHED));

        // then - no b left behind from the template's conditions; the poll's other keys kept
        var request = firstRequest(result);
        assertThat(request.get("skipCondition")).isEqualTo(Map.of("a", "${env.skipReads}", "func", "isTrue"));
        var repeatUntil = (Map<?, ?>) ((Map<?, ?>) request.get("flowControl")).get("repeatUntil");
        assertThat(repeatUntil.get("condition"))
                .isEqualTo(Map.of("a", "${response.json.$.state}", "func", "isNotBlank"));
        assertThat(repeatUntil.get("maxAttempts")).isEqualTo(new BigDecimal("5"));
    }

    @Test
    void expand_mergesASkipConditionByKeyWhenTheCallSiteNamesNoFunc() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: authed
                    skipCondition:
                      b: test
                """, Map.of("authed", AUTHED));

        // then
        assertThat(firstRequest(result).get("skipCondition"))
                .isEqualTo(Map.of("a", "${env.stage}", "func", "isEqualTo", "b", "test"));
    }

    @Test
    void expand_mergesAKeyNamedTypeOrFuncAnywhereElseByKey() {
        // given
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                      body:
                        json:
                          type: user
                          func: reader
                          name: alice
                """;

        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: typed
                    requestDefinition:
                      body:
                        json:
                          type: admin
                """, Map.of("typed", template));

        // then - a body field is data, whatever it is called
        var body = (Map<?, ?>) ((Map<?, ?>) firstRequest(result).get("requestDefinition")).get("body");
        assertThat(body.get("json")).isEqualTo(Map.of("type", "admin", "func", "reader", "name", "alice"));
    }

    @Test
    void expand_deletesAKeyTheCallSiteRemoves() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: one
                    requestDefinition:
                      headers:
                        X-Trace: !remove
                """, Map.of("one", ONE));

        // then
        var definition = (Map<?, ?>) firstRequest(result).get("requestDefinition");
        assertThat(definition.get("headers")).isEqualTo(Map.of("Accept", "application/json"));
    }

    @Test
    void expand_keepsACallSiteRemoveThatFindsNothingForALaterMerge() {
        // when - defaults may still hold X-Tenant
        var result = expandWith("""
                name: users
                requests:
                  - template: one
                    requestDefinition:
                      headers:
                        X-Tenant: !remove
                """, Map.of("one", ONE));

        // then
        var definition = (Map<?, ?>) firstRequest(result).get("requestDefinition");
        assertThat(mapOf(definition.get("headers"))).containsEntry("X-Tenant", RemoveMarker.INSTANCE);
    }

    @Test
    void expand_sendsAPlaceholderInACallSiteKeyAsWrittenAndWarns() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: greet
                    args:
                      who: bob
                    name: "hello {{who}}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        var result = TemplateExpander.expand(document, source(Map.of("greet", GREET)), SUITE_ORIGIN, warnings::add);

        // then
        assertThat(firstRequest(result)).containsEntry("name", "hello {{who}}");
        assertThat(warnings)
                .anySatisfy(warning -> assertThat(warning)
                        .contains("'{{who}}' is sent as written")
                        .endsWith("at line 6, column 5"));
    }

    @Test
    void expand_placesCallSiteValuesWhereTheCallWroteThemAndTheMergedItemAtTheCall() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: one
                    name: create bob
                    requestDefinition:
                      method: PUT
                """, Map.of("one", ONE));

        // then
        var call = new SourcePosition(3, 5);
        var one = "file:/work/api/templates/one.brat-template.yaml";
        assertThat(result.positions().at("/requests/0")).hasValue(call);
        assertThat(result.positions().at("/requests/0/name")).hasValue(new SourcePosition(4, 5));
        assertThat(result.positions().at("/requests/0/requestDefinition")).hasValue(new SourcePosition(5, 5));
        assertThat(result.positions().at("/requests/0/requestDefinition/method"))
                .hasValue(new SourcePosition(6, 7));
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(4, 7).inFile(one).via(TemplateExpander.USED, call));
    }

    @Test
    void expand_rejectsCallSiteKeysOnATemplateOfSeveralRequestsNamingTheKeyTheTemplateAndTheCount() {
        // then
        assertCallRejected("name: renamed", TEMP_USER, "at line 4, column 5", "'name'", "'temp-user'", "2");
    }

    @Test
    void expand_rejectsCallSiteKeysOnATemplateOfNoItem() {
        // then
        assertCallRejected("name: renamed", "requests: []\n", "at line 4, column 5", "'name'", "'temp-user'", "0");
    }

    @Test
    void expand_rejectsCallSiteKeysOnAnAssertionsTemplateOfSeveralAssertions() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: problem-json
                          severity: WARN
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() ->
                        TemplateExpander.expand(document, source(Map.of("problem-json", PROBLEM_JSON)), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContainingAll("'severity'", "one assertion", "'problem-json'", "2")
                .hasMessageEndingWith("at line 7, column 11");
    }

    @Test
    void expand_countsTheItemsForCallSiteKeysAfterNesting() {
        // given - one item in outer's own list, two once its call is expanded
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: outer
                    name: renamed
                """, YamlLimits.SUITE);
        var source = source(Map.of("outer", "requests:\n  - template: temp-user\n", "temp-user", TEMP_USER));

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContainingAll("'name'", "'outer'", "2")
                .hasMessageEndingWith("at line 4, column 5");
    }

    // ---------- the assertions kind ----------

    private static final String PROBLEM_JSON = """
            assertions:
              - a: "${response.statusCode}"
                func: isEqualTo
                b: 404
              - a: "${response.json.$.error}"
                func: isNotBlank
            """;

    private static final String CHECKS_AROUND_A_CALL = """
            name: users
            requests:
              - name: read
                responseActions:
                  assertions:
                    - func: isNotBlank
                      a: before
                    - template: problem-json
                    - func: isNotBlank
                      a: after
            """;

    @Test
    void expand_splicesAnAssertionsTemplateIntoARequestsAssertionsInOrder() {
        // when
        var result = expandWith(CHECKS_AROUND_A_CALL, Map.of("problem-json", PROBLEM_JSON));

        // then
        assertThat(operandsOf(assertionsOf(firstRequest(result))))
                .containsExactly("before", "${response.statusCode}", "${response.json.$.error}", "after");
    }

    @Test
    void expand_splicesAnAssertionsTemplateIntoASubSuitesRequestBesideARequestsCall() {
        // when
        var result = expandWith("""
                name: users
                subSuites:
                  - name: inner
                    requests:
                      - template: temp-user
                      - name: read
                        responseActions:
                          assertions:
                            - template: problem-json
                """, Map.of("temp-user", TEMP_USER, "problem-json", PROBLEM_JSON));

        // then
        var requests = (List<?>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) result.root()).get("subSuites")).getFirst())
                .get("requests");
        assertThat(requests).hasSize(3);
        assertThat((List<?>) assertionsOf(requests.get(2))).hasSize(2);
    }

    @Test
    void expand_splicesAnAssertionsTemplateIntoARequestATemplateGives() {
        // given
        var checkedRead = """
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: problem-json
                """;

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: checked-read\n",
                Map.of("checked-read", checkedRead, "problem-json", PROBLEM_JSON));

        // then
        assertThat((List<?>) assertionsOf(firstRequest(result))).hasSize(2);
    }

    private static final String ONE_CHECK = """
            assertions:
              - a: "${response.statusCode}"
                func: isEqualTo
                b: 200
            """;

    @Test
    void expand_mergesCallSiteKeysOverTheOneAssertion() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: one-check
                          b: 204
                          severity: WARN
                """, Map.of("one-check", ONE_CHECK));

        // then
        assertThat((List<?>) assertionsOf(firstRequest(result)))
                .singleElement()
                .isEqualTo(Map.of(
                        "a",
                        "${response.statusCode}",
                        "func",
                        "isEqualTo",
                        "b",
                        new BigDecimal("204"),
                        "severity",
                        "WARN"));
    }

    @Test
    void expand_replacesTheAssertionWholeWhenTheCallSiteNamesItsFunc() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: one-check
                          a: "${response.body}"
                          func: isBlank
                """, Map.of("one-check", ONE_CHECK));

        // then
        assertThat((List<?>) assertionsOf(firstRequest(result)))
                .singleElement()
                .isEqualTo(Map.of("a", "${response.body}", "func", "isBlank"));
    }

    @Test
    void expand_rejectsARequestsTemplateInAnAssertionsListNamingItAndTheList() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: temp-user
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(
                        () -> TemplateExpander.expand(document, source(Map.of("temp-user", TEMP_USER)), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'temp-user' holds requests, used in an assertions list")
                .hasMessageEndingWith("at line 6, column 11");
    }

    @Test
    void expand_keepsTheOtherResponseActionsAndTheirPositionsBesideAnAssertionsCall() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      setVars:
                        id: "${response.json.$.id}"
                      assertions:
                        - template: problem-json
                """, Map.of("problem-json", PROBLEM_JSON));

        // then
        var actions = (Map<?, ?>) firstRequest(result).get("responseActions");
        assertThat(actions.get("setVars")).isEqualTo(Map.of("id", "${response.json.$.id}"));
        assertThat(result.positions().at("/requests/0/responseActions/setVars/id"))
                .hasValue(new SourcePosition(6, 9));
    }

    @Test
    void expand_rejectsACasesTemplateInARequestsListNamingItsKind() {
        // given
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: lobs\n", YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(
                        document, source(Map.of("lobs", "cases:\n  - name: retail\n")), SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'lobs' holds cases, used in a requests list")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_rejectsATemplateWhoseAssertionsAreNotAList() {
        // then
        assertTemplateRejected("assertions:\n  func: isBlank\n", "'assertions'", "list");
    }

    @Test
    void expand_placesAnAssertionsTemplatesValuesInItsFileUsedAtTheCall() {
        // when
        var result = expandWith(CHECKS_AROUND_A_CALL, Map.of("problem-json", PROBLEM_JSON));

        // then
        var call = new SourcePosition(8, 11);
        assertThat(result.positions().at("/requests/0/responseActions/assertions/2/func"))
                .hasValue(new SourcePosition(6, 5)
                        .inFile("file:/work/api/templates/problem-json.brat-template.yaml")
                        .via(TemplateExpander.USED, call));
    }

    @Test
    void expand_placesTheSuitesOwnAssertionsAtTheirNewPointers() {
        // when
        var result = expandWith(CHECKS_AROUND_A_CALL, Map.of("problem-json", PROBLEM_JSON));

        // then
        assertThat(result.positions().at("/requests/0/responseActions/assertions/3/a"))
                .hasValue(new SourcePosition(10, 11));
        assertThat(result.positions().at("/requests/0/responseActions/assertions/0/a"))
                .hasValue(new SourcePosition(7, 11));
    }

    // ---------- nesting ----------

    private static final String GREET = """
            args:
              who:
            requests:
              - name: "greet {{who}}"
            """;

    private static final String TWICE = """
            args:
              user:
            requests:
              - template: greet
                args:
                  who: "{{user}}"
              - name: "after {{user}}"
            """;

    private static final String CALLS_TWICE = """
            name: users
            requests:
              - template: twice
                args:
                  user: bob
            """;

    @Test
    void expand_expandsACallInsideATemplateWithTheOuterCallsArgs() {
        // when
        var result = expandWith(CALLS_TWICE, Map.of("twice", TWICE, "greet", GREET));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("greet bob", "after bob");
    }

    @Test
    void expand_takesANestedTemplatesNameFromAPlaceholder() {
        // given - the hook defaults to a template of no assertions
        var hooked = """
                args:
                  checks: no-checks
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: "{{checks}}"
                """;

        // when
        var result = expandWith(
                """
                name: users
                requests:
                  - template: hooked
                  - template: hooked
                    args:
                      checks: problem-json
                """, Map.of("hooked", hooked, "no-checks", "assertions: []\n", "problem-json", PROBLEM_JSON));

        // then
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat((List<?>) assertionsOf(requests.get(0))).isEmpty();
        assertThat((List<?>) assertionsOf(requests.get(1))).hasSize(2);
    }

    @Test
    void expand_asksTheSourceOnceForANameUsedAtSeveralDepths() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: greet
                    args:
                      who: alice
                  - template: twice
                    args:
                      user: bob
                """, YamlLimits.SUITE);
        var asked = new HashMap<String, Integer>();
        var templates = source(Map.of("twice", TWICE, "greet", GREET));
        TemplateSource counting = name -> {
            asked.merge(name, 1, Integer::sum);
            return templates.find(name);
        };

        // when
        TemplateExpander.expand(document, counting, SUITE_ORIGIN);

        // then
        assertThat(asked).isEqualTo(Map.of("greet", 1, "twice", 1));
    }

    @Test
    void expand_placesANestedTemplatesValuesUsedAtEachCallInnermostFirst() {
        // when
        var result = expandWith(CALLS_TWICE, Map.of("twice", TWICE, "greet", GREET));

        // then
        var expected = new SourcePosition(4, 5)
                .inFile("file:/work/api/templates/greet.brat-template.yaml")
                .via(
                        TemplateExpander.USED,
                        new SourcePosition(4, 5).inFile("file:/work/api/templates/twice.brat-template.yaml"))
                .via(TemplateExpander.USED, new SourcePosition(3, 5));
        assertThat(result.positions().at("/requests/0/name")).hasValue(expected);
        assertThat(expected.render(SUITE_ORIGIN, "file:/work/api/templates/greet.brat-template.yaml"))
                .isEqualTo(
                        "line 4, column 5, used at file:/work/api/templates/twice.brat-template.yaml line 4, column 5,"
                                + " used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_rejectsAnErrorAtANestedCallInItsTemplateUsedAtTheOuterCall() {
        // given
        var twiceBad = """
                requests:
                  - template: greet
                    args:
                      whom: bob
                """;
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: twice-bad\n", YamlLimits.SUITE);
        var source = source(Map.of("twice-bad", twiceBad, "greet", GREET));

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/twice-bad.brat-template.yaml: ")
                .hasMessageContaining("'whom' is not an arg of 'greet'")
                .hasMessageEndingWith("at line 4, column 7, used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_rejectsATemplateThatCallsItselfShowingTheChain() {
        // given
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: loop\n", YamlLimits.SUITE);
        var source = source(Map.of("loop", "requests:\n  - template: loop\n"));

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/loop.brat-template.yaml: ")
                .hasMessageContainingAll("'loop'", "loop → loop")
                .hasMessageEndingWith("at line 2, column 5, used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_rejectsACycleThroughSeveralTemplatesShowingTheChain() {
        // given
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: a\n", YamlLimits.SUITE);
        var source = source(Map.of("a", "requests:\n  - template: b\n", "b", "requests:\n  - template: a\n"));

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/b.brat-template.yaml: ")
                .hasMessageContaining("a → b → a")
                .hasMessageEndingWith("at line 2, column 5, used at file:/work/api/templates/a.brat-template.yaml"
                        + " line 2, column 5, used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_acceptsATemplateUsedTwiceWhereNoChainRepeatsIt() {
        // given - greet side by side, and in two branches
        var top = """
                requests:
                  - template: left
                  - template: right
                  - template: greet
                    args:
                      who: c
                  - template: greet
                    args:
                      who: d
                """;
        var left = "requests:\n  - template: greet\n    args:\n      who: a\n";
        var right = "requests:\n  - template: greet\n    args:\n      who: b\n";

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: top\n",
                Map.of("top", top, "left", left, "right", right, "greet", GREET));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("greet a", "greet b", "greet c", "greet d");
    }

    @Test
    void expand_warnsAboutAFunctionArgAtEachLevelCountingOnlyItsOwnTemplatesPlaces() {
        // given - wrap places id once, as one arg; twice-used places x twice
        var wrap = """
                args:
                  id:
                requests:
                  - template: twice-used
                    args:
                      x: "{{id}}"
                """;
        var twiceUsed = """
                args:
                  x:
                requests:
                  - name: a
                    requestDefinition:
                      url: "http://x/{{x}}"
                      headers:
                        X-Id: "{{x}}"
                """;
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: wrap
                    args:
                      id: "${__uuid}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(
                document, source(Map.of("wrap", wrap, "twice-used", twiceUsed)), SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings)
                .filteredOn(warning -> warning.contains("function call"))
                .singleElement()
                .satisfies(warning -> assertThat(warning).contains("'x'", "2 places", "'twice-used'"));
    }

    // ---------- size ----------

    /** A template of one request standing for {@code x}, whose default is {@link #THOUSAND_VALUES}. */
    private static final String THOUSAND = "args:\n  x: " + flowList(999) + "\nrequests:\n  - \"{{x}}\"\n";

    /** How many values one call of {@link #THOUSAND} produces: the list {@code x} and its 999 items. */
    private static final int THOUSAND_VALUES = 1_000;

    @Test
    void expand_rejectsADocumentProducingMoreThanTheLimitAtTheCallThatPassesIt() {
        // given - 1,000 calls produce 1,000,000 values, the 1,001st passes the limit
        var suite = new StringBuilder("name: users\nrequests:\n");
        for (var i = 0; i <= TemplateExpander.MAX_VALUES / THOUSAND_VALUES; i++) {
            suite.append("  - template: many\n");
        }

        // then
        assertThatThrownBy(() -> expandWith(suite.toString(), Map.of("many", THOUSAND)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("1000000")
                .hasMessageEndingWith("at line 1003, column 5");
    }

    @Test
    void expand_acceptsADocumentProducingExactlyTheLimit() {
        // given
        var suite = new StringBuilder("name: users\nrequests:\n");
        for (var i = 0; i < TemplateExpander.MAX_VALUES / THOUSAND_VALUES; i++) {
            suite.append("  - template: many\n");
        }

        // when
        var result = expandWith(suite.toString(), Map.of("many", THOUSAND));

        // then
        assertThat((List<?>) ((Map<?, ?>) result.root()).get("requests")).hasSize(1_000);
    }

    @Test
    void expand_doesNotCountTheDocumentsOwnValues() {
        // given - a suite of 600,000 values of its own, and a call producing 1,000 more
        var suite = "name: users\nbig: " + flowList(600_000) + "\nrequests:\n  - template: many\n";

        // when
        var result = expandWith(suite, Map.of("many", THOUSAND));

        // then
        assertThat((List<?>) ((Map<?, ?>) result.root()).get("requests")).hasSize(1);
    }

    @Test
    void expand_doesNotCountTheValuesOfAnArgsDefault() {
        // given - a default of 600,000 values the template never places, resolved at each of two calls
        var unplaced = "args:\n  x: " + flowList(599_999) + "\nrequests:\n  - name: r\n";

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: unplaced\n  - template: unplaced\n",
                Map.of("unplaced", unplaced));

        // then
        assertThat((List<?>) ((Map<?, ?>) result.root()).get("requests")).hasSize(2);
    }

    @Test
    void expand_doesNotCountTheCallSiteKeysMergedIntoTheRequest() {
        // given - three calls each merging a call-site key of 500,000 values: 1,500,000 if they counted
        var call = "  - template: one\n    big: *big\n";
        var suite = "name: users\nshared: &big " + flowList(500_000) + "\nrequests:\n" + call.repeat(3);

        // when
        var result = expandWith(suite, Map.of("one", "requests:\n  - name: r\n"));

        // then
        assertThat((List<?>) ((Map<?, ?>) result.root()).get("requests")).hasSize(3);
    }

    @Test
    void expand_countsANestedCallsValuesOnceWhereTheyAreProduced() {
        // given - 600 items of 1,000 values each through one more level: 600,000 once, 1,200,000 if counted twice
        var many = new StringBuilder("args:\n  x: " + flowList(999) + "\nrequests:\n");
        for (var i = 0; i < 600; i++) {
            many.append("  - \"{{x}}\"\n");
        }

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: outer\n",
                Map.of("outer", "requests:\n  - template: many\n", "many", many.toString()));

        // then
        assertThat((List<?>) ((Map<?, ?>) result.root()).get("requests")).hasSize(600);
    }

    @Test
    void expand_stopsAnArgMultipliedThroughNestingAtTheLimit() {
        // given - each level puts its arg in ten places of the next: a 10-character arg becomes 10^6 strings
        var templates = new LinkedHashMap<String, String>();
        var ten = String.join(", ", Collections.nCopies(10, "\"{{x}}\""));
        for (var level = 0; level < 6; level++) {
            templates.put(
                    "t" + level,
                    "args:\n  x:\nrequests:\n  - template: t" + (level + 1) + "\n    args:\n      x: [" + ten + "]\n");
        }
        templates.put("t6", "args:\n  x:\nrequests:\n  - name: r\n    body: \"{{x}}\"\n");

        // then
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: t0\n    args:\n      x: aaaaaaaaaa\n", templates))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000");
    }

    @Test
    void expand_rejectsATagInATemplateOtherThanRemovePlacingItInTheTemplateUsedAtTheCall() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: typo\n",
                        Map.of("typo", "requests:\n  - name: r\n    headers:\n      X: !remvoe\n")))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/typo.brat-template.yaml: ")
                .hasMessageContaining("'!remvoe'")
                .hasMessageContaining("line 4")
                .hasMessageEndingWith("used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    // ---------- depth ----------

    @Test
    void expand_acceptsACallNestedExactlyTheLimitDeep() {
        // when
        var result = expandWith("name: users\nrequests:\n  - template: t1\n", chainOf(TemplateExpander.MAX_DEPTH));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("deepest");
    }

    @Test
    void expand_rejectsACallNestedDeeperThanTheLimitShowingTheChain() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: t1\n", chainOf(TemplateExpander.MAX_DEPTH + 1)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/t32.brat-template.yaml: ")
                .hasMessageContaining("32")
                .hasMessageContaining("t1 → t2 → t3")
                .hasMessageContaining("t32 → t33");
    }

    @Test
    void expand_rejectsANameThatGrowsAtEachLevelThroughNamesAliasingOneTemplate() {
        // given - every name ending in 'a' is one file, as a symlink 'loop -> .' makes 'a', 'loop/a', …
        var body = "args:\n  p: \"\"\nrequests:\n  - template: \"{{p}}loop/a\"\n    args:\n      p: \"{{p}}loop/\"\n";
        TemplateSource aliasing = name ->
                Optional.of(new SourceDocument(body, "file:/work/api/templates/" + name + ".brat-template.yaml"));
        var document = YamlComposer.compose("name: users\nrequests:\n  - template: a\n", YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, aliasing, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("32");
    }

    /**
     * Templates {@code t1} to {@code t<depth>}, each calling the next and the last holding one request named
     * {@code deepest}.
     *
     * @param depth how many
     * @return the templates by name
     */
    private static Map<String, String> chainOf(int depth) {
        var templates = new LinkedHashMap<String, String>();
        for (var level = 1; level < depth; level++) {
            templates.put("t" + level, "requests:\n  - template: t" + (level + 1) + "\n");
        }
        templates.put("t" + depth, "requests:\n  - name: deepest\n");
        return templates;
    }

    /**
     * A flow list of {@code size} items, each {@code v}: {@code size + 1} values.
     *
     * @param size how many items
     * @return the list as YAML
     */
    private static String flowList(int size) {
        return "[" + String.join(", ", Collections.nCopies(size, "v")) + "]";
    }

    // ---------- cases ----------

    private static final String INLINE = """
            name: users
            requests:
              - name: create refuses
                requestDefinition:
                  url: http://x/create
                  body:
                    json:
                      username: carol
                      age: 30
                responseActions:
                  assertions:
                    - a: "${response.statusCode}"
                      func: isEqualTo
                      b: "{{status}}"
                cases:
                  - name: username missing
                    requestDefinition:
                      body:
                        json:
                          username: !remove
                    args:
                      status: 400
                  - name: age of the wrong type
                    requestDefinition:
                      body:
                        json:
                          age: thirty
                    args:
                      status: 422
            """;

    @Test
    void expand_replacesARequestWithCasesByOneRequestPerCaseNamedAfterIt() {
        // when
        var result = expandWith(INLINE, Map.of());

        // then
        assertThat(namesOf(result.root(), "/requests"))
                .containsExactly("create refuses [username missing]", "create refuses [age of the wrong type]");
        assertThat(firstRequest(result)).doesNotContainKey("cases");
    }

    @Test
    void expand_keepsTheRequestsAroundARequestWithCasesInOrder() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: before
                  - name: read
                    cases:
                      - name: a
                      - name: b
                  - name: after
                """, Map.of());

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("before", "read [a]", "read [b]", "after");
    }

    @Test
    void expand_substitutesEachCasesArgsIntoTheRequest() {
        // when
        var result = expandWith(INLINE, Map.of());

        // then
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(operandsB(assertionsOf(requests.get(0)))).containsExactly(new BigDecimal("400"));
        assertThat(operandsB(assertionsOf(requests.get(1)))).containsExactly(new BigDecimal("422"));
    }

    @Test
    void expand_mergesEachCasesKeysOverTheRequest() {
        // when
        var result = expandWith(INLINE, Map.of());

        // then - the first case removes a field, the second replaces one
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(jsonBodyOf(requests.get(0))).isEqualTo(Map.of("age", new BigDecimal("30")));
        assertThat(jsonBodyOf(requests.get(1))).isEqualTo(Map.of("username", "carol", "age", "thirty"));
    }

    @Test
    void expand_replacesAnAuthWholeWhenACaseNamesItsType() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    auth:
                      type: basic
                      args:
                        username: alice
                    cases:
                      - name: anonymous
                        auth:
                          type: none
                """, Map.of());

        // then
        assertThat(firstRequest(result).get("auth")).isEqualTo(Map.of("type", "none"));
    }

    @Test
    void expand_keepsACaseRemoveThatFindsNothingForALaterMerge() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x
                    cases:
                      - name: no tenant
                        requestDefinition:
                          headers:
                            X-Tenant: !remove
                """, Map.of());

        // then
        var definition = (Map<?, ?>) firstRequest(result).get("requestDefinition");
        assertThat(mapOf(definition.get("headers"))).containsEntry("X-Tenant", RemoveMarker.INSTANCE);
    }

    @Test
    void expand_placesARequestsValuesInEachCaseAndACasesValuesWhereTheCaseWroteThem() {
        // when
        var result = expandWith(INLINE, Map.of());

        // then
        var firstCase = new SourcePosition(16, 9);
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(5, 7).via(TemplateExpander.IN_CASE + " 'username missing'", firstCase));
        assertThat(result.positions().at("/requests/0/name")).hasValue(firstCase);
        assertThat(result.positions().at("/requests/0/responseActions/assertions/0/b"))
                .hasValue(new SourcePosition(22, 11));
        assertThat(result.positions().at("/requests/1/requestDefinition/body/json/age"))
                .hasValue(new SourcePosition(27, 15));
    }

    @Test
    void expand_warnsAboutAPlaceholderInACaseButNotInTheRequestItFillsIn() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: "http://x/{{id}}"
                    cases:
                      - name: a
                        requestDefinition:
                          method: "{{id}}"
                        args:
                          id: "{{literal}}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        var result = TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN, warnings::add);

        // then - a case's key and its args' values are sent as written
        var definition = (Map<?, ?>) firstRequest(result).get("requestDefinition");
        assertThat(definition.get("method")).isEqualTo("{{id}}");
        assertThat(definition.get("url")).isEqualTo("http://x/{{literal}}");
        assertThat(warnings)
                .hasSize(2)
                .allSatisfy(warning -> assertThat(warning).contains("is sent as written"))
                .noneSatisfy(warning -> assertThat(warning).endsWith("at line 5, column 7"));
    }

    @Test
    void expand_warnsAboutAFunctionArgOncePerCaseItLandsInSeveralPlacesOf() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: create
                    requestDefinition:
                      url: "http://x/{{id}}"
                      headers:
                        X-Id: "{{id}}"
                    cases:
                      - name: a
                        args:
                          id: "${__uuid}"
                      - name: b
                        args:
                          id: "${__uuid}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings)
                .filteredOn(warning -> warning.contains("function call"))
                .hasSize(2)
                .allSatisfy(warning -> assertThat(warning).contains("'id'", "2 places of the request"));
    }

    @Test
    void expand_expandsCasesOnARequestInATemplatesListWithTheirKeys() {
        // given
        var template = """
                args:
                  user:
                requests:
                  - name: "read {{user}}"
                    requestDefinition:
                      url: "http://x/users/{{user}}"
                    cases:
                      - name: as admin
                        auth:
                          type: bearer
                          args:
                            token: "{{user}}-admin"
                      - name: anonymous
                        auth:
                          type: none
                """;

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: reads\n    args:\n      user: bob\n", Map.of("reads", template));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read bob [as admin]", "read bob [anonymous]");
        assertThat(firstRequest(result).get("auth"))
                .isEqualTo(Map.of("type", "bearer", "args", Map.of("token", "bob-admin")));
    }

    @Test
    void expand_rejectsACasesArgsInATemplatesListSayingWhereValuesComeFrom() {
        // then
        assertTemplateRejected(
                "requests:\n  - name: r\n    cases:\n      - name: a\n        args:\n          x: 1\n",
                "'args'",
                "template's args");
    }

    @Test
    void expand_countsTheValuesOfEachRequestACaseMakesTowardTheLimit() {
        // given - each case copies a request of 1,000 values: the 1,001st case passes the limit
        var suite = new StringBuilder("name: users\nrequests:\n  - name: r\n    items: " + flowList(997) + "\n");
        suite.append("    cases:\n");
        for (var i = 0; i <= TemplateExpander.MAX_VALUES / 1_000; i++) {
            suite.append("      - name: c").append(i).append('\n');
        }
        var document = YamlComposer.compose(suite.toString(), YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000")
                .hasMessageEndingWith("at line 1006, column 9");
    }

    // ---------- cases: what an inline request and its cases may hold ----------

    @Test
    void expand_rejectsCasesThatAreNotAList() {
        // then
        assertCasesRejected(" none\n", "at line 6, column 5", "'cases'", "list");
    }

    @Test
    void expand_rejectsAnEmptyListOfCases() {
        // then
        assertCasesRejected(" []\n", "at line 6, column 5", "'cases'", "at least one");
    }

    @Test
    void expand_rejectsACaseThatIsNotAMapping() {
        // then
        assertCasesRejected("\n      - just text\n", "at line 7, column 9", "mapping");
    }

    @Test
    void expand_rejectsACaseWithoutANameAtTheCase() {
        // then
        assertCasesRejected("\n      - args:\n          v: 1\n", "at line 7, column 9", "'name'");
    }

    @Test
    void expand_rejectsACaseNameHoldingASlash() {
        // then
        assertCasesRejected(
                "\n      - name: a/b\n        args:\n          v: 1\n", "at line 7, column 9", "'a/b'", "'/'");
    }

    @Test
    void expand_rejectsACaseNamedAsAnEarlierOneAtTheLaterOne() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: 1\n      - name: a\n        args:\n          v: 2\n",
                "at line 10, column 9",
                "'a'");
    }

    @Test
    void expand_rejectsACaseHoldingCases() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: 1\n        cases: x\n",
                "at line 10, column 9",
                "'cases'");
    }

    @Test
    void expand_readsACaseHoldingTemplateAsASetCallRejectingItsOtherKeys() {
        // then - a case's own keys cannot sit beside a set's call, which has no one case to change
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: 1\n        template: x\n",
                "at line 7, column 9",
                "'name' beside 'template' in a cases list");
    }

    @Test
    void expand_rejectsACasesArgsThatAreNotAMapping() {
        // then
        assertCasesRejected("\n      - name: a\n        args: 1\n", "at line 8, column 9", "'args'");
    }

    @Test
    void expand_rejectsRemoveAsACasesArg() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: !remove\n", "at line 9, column 11", "'!remove'");
    }

    @Test
    void expand_rejectsACasesArgThatNoPlaceholderInTheRequestUses() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: 1\n          w: 2\n",
                "at line 10, column 11",
                "'w'",
                "'a'");
    }

    @Test
    void expand_rejectsAPlaceholderACaseDoesNotGiveNamingTheFirstSuchCase() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: 1\n      - name: b\n      - name: c\n",
                "at line 5, column 7",
                "'{{v}}'",
                "'b'");
    }

    @Test
    void expand_rejectsAnUnquotedPlaceholderInARequestWithCasesSayingItMustBeQuoted() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      method: {{verb}}
                    cases:
                      - name: a
                        args:
                          verb: GET
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("must be quoted")
                .hasMessageEndingWith("at line 5, column 7");
    }

    @Test
    void expand_rejectsAnArgWrittenAsATokenInARequestWithCases() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: users
                        requests:
                          - name: read
                            requestDefinition:
                              url: "http://x/${args.v}"
                            cases:
                              - name: a
                                args:
                                  v: 1
                        """, Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("template args are written {{v}}");
    }

    @Test
    void expand_rejectsARequestWithCasesAndNoName() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: users
                        requests:
                          - requestDefinition:
                              url: http://x
                            cases:
                              - name: a
                        """, Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'name'")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_rejectsABlankCaseNameAtTheName() {
        // then
        assertCasesRejected("\n      - name: \" \"\n        args:\n          v: 1\n", "at line 7, column 9", "'name'");
    }

    @Test
    void expand_rejectsAnUnquotedPlaceholderInACasesArg() {
        // then
        assertCasesRejected(
                "\n      - name: a\n        args:\n          v: {{w}}\n",
                "at line 9, column 11",
                "'{{w}}' is a template placeholder");
    }

    @Test
    void expand_rejectsAPlaceholderNamingNothingInARequestWithCases() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: "http://x/{{}}"
                    cases:
                      - name: a
                """, YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("is not a placeholder name")
                .hasMessageEndingWith("at line 5, column 7");
    }

    @Test
    void expand_expandsAnAssertionsCallInARequestWithCasesWithEachCasesValues() {
        // given
        var checks = "args:\n  status:\nassertions:\n  - a: \"${response.statusCode}\"\n    func: isEqualTo\n"
                + "    b: \"{{status}}\"\n";

        // when
        var result = expandWith("""
                name: users
                requests:
                  - name: read
                    responseActions:
                      assertions:
                        - template: status-is
                          args:
                            status: "{{status}}"
                    cases:
                      - name: found
                        args:
                          status: 200
                      - name: gone
                        args:
                          status: 410
                """, Map.of("status-is", checks));

        // then
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(operandsB(assertionsOf(requests.get(0)))).containsExactly(new BigDecimal("200"));
        assertThat(operandsB(assertionsOf(requests.get(1)))).containsExactly(new BigDecimal("410"));
    }

    @Test
    void expand_expandsTheCallsInTheTemplateACallWithCasesUses() {
        // given
        var checks = "assertions:\n  - a: \"${response.statusCode}\"\n    func: isEqualTo\n    b: 200\n";
        var read = """
                args:
                  id:
                requests:
                  - name: "read {{id}}"
                    responseActions:
                      assertions:
                        - template: ok
                """;

        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: read
                    cases:
                      - name: alice
                        args:
                          id: alice
                """, Map.of("read", read, "ok", checks));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read alice [alice]");
        assertThat(operandsB(assertionsOf(firstRequest(result)))).containsExactly(new BigDecimal("200"));
    }

    @Test
    void expand_expandsACallWithCasesInATemplatesListWithTheirKeys() {
        // given
        var inner = "args:\n  id:\nrequests:\n  - name: \"read {{id}}\"\n";
        var outer = """
                requests:
                  - template: inner
                    args:
                      id: bob
                    cases:
                      - name: anonymous
                        auth:
                          type: none
                """;

        // when
        var result =
                expandWith("name: users\nrequests:\n  - template: outer\n", Map.of("outer", outer, "inner", inner));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read bob [anonymous]");
        assertThat(firstRequest(result).get("auth")).isEqualTo(Map.of("type", "none"));
    }

    @Test
    void expand_warnsAboutAPlaceholderInACallsCasesAndInARequestsCasesInASubSuite() {
        // given
        var document = YamlComposer.compose("""
                name: users
                requests:
                  - template: read-user
                    cases:
                      - name: a
                        args:
                          id: "{{one}}"
                subSuites:
                  - name: inner
                    requests:
                      - name: read
                        requestDefinition:
                          url: "http://x/{{id}}"
                        cases:
                          - name: b
                            args:
                              id: "{{two}}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(document, source(Map.of("read-user", READ_USER)), SUITE_ORIGIN, warnings::add);

        // then - the sub-suite request's own url is substituted, so it is not warned about
        assertThat(warnings)
                .filteredOn(warning -> warning.contains("is sent as written"))
                .hasSize(2)
                .anySatisfy(warning -> assertThat(warning).contains("'{{one}}'"))
                .anySatisfy(warning -> assertThat(warning).contains("'{{two}}'"));
    }

    // ---------- cases: shared case sets ----------

    private static final String SET_ORIGIN = "file:/work/api/templates/invalid-usernames.brat-template.yaml";

    private static final String INVALID_USERNAMES = """
            cases:
              - name: empty
                args:
                  username: ""
              - name: blank
                args:
                  username: "   "
            """;

    private static final String CREATE_WITH_SET = """
            name: users
            requests:
              - name: create
                requestDefinition:
                  url: http://x/create
                  body:
                    json:
                      username: "{{username}}"
                cases:
                  - template: invalid-usernames
                  - name: taken
                    args:
                      username: alice
            """;

    @Test
    void expand_splicesASetsCasesInPlaceBesideTheRequestsOwn() {
        // when
        var result = expandWith(CREATE_WITH_SET, Map.of("invalid-usernames", INVALID_USERNAMES));

        // then
        assertThat(namesOf(result.root(), "/requests"))
                .containsExactly("create [empty]", "create [blank]", "create [taken]");
        assertThat(jsonBodyOf(firstRequest(result))).isEqualTo(Map.of("username", ""));
    }

    @Test
    void expand_placesASplicedCaseInTheSetUsedAtTheCall() {
        // when
        var result = expandWith(CREATE_WITH_SET, Map.of("invalid-usernames", INVALID_USERNAMES));

        // then - the case's own values are in the set, used at the call; the request's values pass through both
        var inSet = new SourcePosition(2, 5).inFile(SET_ORIGIN);
        assertThat(result.positions().at("/requests/0/name"))
                .hasValue(inSet.via(TemplateExpander.USED, new SourcePosition(10, 9)));
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(5, 7)
                        .via(TemplateExpander.IN_CASE + " 'empty'", inSet)
                        .via(TemplateExpander.USED, new SourcePosition(10, 9)));
    }

    @Test
    void expand_splicesASetIntoTheCasesOfACall() {
        // given
        var set = "cases:\n  - name: alice\n    args:\n      id: alice\n  - name: bob\n    args:\n      id: bob\n";

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: read-user\n    cases:\n      - template: people\n",
                Map.of("read-user", READ_USER, "people", set));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read alice [alice]", "read bob [bob]");
    }

    @Test
    void expand_substitutesASetWithItsCallsArgs() {
        // given
        var set = """
                args:
                  prefix:
                cases:
                  - name: "{{prefix}} only"
                    args:
                      username: "{{prefix}}"
                """;
        var suite = CREATE_WITH_SET.replace(
                "      - template: invalid-usernames\n",
                "      - template: invalid-usernames\n        args:\n          prefix: x\n");

        // when
        var result = expandWith(suite, Map.of("invalid-usernames", set));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("create [x only]", "create [taken]");
        assertThat(jsonBodyOf(firstRequest(result))).isEqualTo(Map.of("username", "x"));
    }

    @Test
    void expand_splicesTheSetsASetLists() {
        // given
        var more = "cases:\n  - template: fewer\n  - name: long\n    args:\n      username: aaaaaaaa\n";
        var suite = CREATE_WITH_SET.replace("template: invalid-usernames", "template: more");

        // when
        var result = expandWith(suite, Map.of("more", more, "fewer", INVALID_USERNAMES));

        // then
        assertThat(namesOf(result.root(), "/requests"))
                .containsExactly("create [empty]", "create [blank]", "create [long]", "create [taken]");
    }

    @Test
    void expand_rejectsASetThatUsesItself() {
        // given
        var suite = CREATE_WITH_SET.replace("template: invalid-usernames", "template: loop");

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("loop", "cases:\n  - template: loop\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'loop' uses itself: loop → loop");
    }

    @Test
    void expand_ignoresAnArgFromASetThatTheRequestDoesNotUse() {
        // given
        var set = "cases:\n  - name: empty\n    args:\n      username: \"\"\n      password: secret\n";

        // when
        var result = expandWith(CREATE_WITH_SET, Map.of("invalid-usernames", set));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("create [empty]", "create [taken]");
    }

    @Test
    void expand_ignoresAnArgFromASetThatTheCalledTemplateDoesNotDeclare() {
        // given
        var set = "cases:\n  - name: alice\n    args:\n      id: alice\n      password: secret\n";

        // when
        var result = expandWith(
                "name: users\nrequests:\n  - template: read-user\n    cases:\n      - template: people\n",
                Map.of("read-user", READ_USER, "people", set));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read alice [alice]");
    }

    @Test
    void expand_stillRejectsAnUnusedArgOfTheRequestsOwnCaseBesideASet() {
        // given
        var suite = CREATE_WITH_SET + "          password: secret\n";

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("invalid-usernames", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'password' of case 'taken'")
                .hasMessageEndingWith("at line 14, column 11");
    }

    @Test
    void expand_rejectsAPlaceholderACaseFromASetDoesNotGiveNamingTheCase() {
        // given
        var suite = CREATE_WITH_SET.replace(
                "          username: \"{{username}}\"\n",
                "          username: \"{{username}}\"\n          age: \"{{age}}\"\n");

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("invalid-usernames", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'{{age}}'", "'empty'");
    }

    @Test
    void expand_rejectsACaseOfASetNamedAsAnEarlierCaseInTheSet() {
        // given
        var suite = """
                name: users
                requests:
                  - name: create
                    requestDefinition:
                      url: "http://x/{{username}}"
                    cases:
                      - name: blank
                        args:
                          username: x
                      - template: invalid-usernames
                """;

        // then - the later of the two is in the set, so the error names the set's file and the call
        assertThatThrownBy(() -> expandWith(suite, Map.of("invalid-usernames", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SET_ORIGIN + ": ")
                .hasMessageContaining("Two cases are named 'blank'")
                .hasMessageEndingWith("at line 5, column 5, used at " + SUITE_ORIGIN + " line 10, column 9");
    }

    @Test
    void expand_rejectsAKeyBesideTemplateInACasesListAtTheKey() {
        // given
        var suite = CREATE_WITH_SET.replace(
                "      - template: invalid-usernames\n", "      - template: invalid-usernames\n        name: x\n");

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("invalid-usernames", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'name' beside 'template' in a cases list", "'args' only")
                .hasMessageEndingWith("at line 11, column 9");
    }

    @Test
    void expand_rejectsAKeyBesideANestedSetCallInTheSet() {
        // given
        var more = "cases:\n  - template: fewer\n    cases: []\n";
        var suite = CREATE_WITH_SET.replace("template: invalid-usernames", "template: more");

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("more", more, "fewer", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/more.brat-template.yaml: ")
                .hasMessageContaining("'cases' beside 'template' in a cases list");
    }

    @Test
    void expand_rejectsAKeyOfACaseInASetOtherThanNameAndArgs() {
        // given
        var set = "cases:\n  - name: empty\n    requestDefinition:\n      method: PUT\n";

        // then
        assertThatThrownBy(() -> expandWith(CREATE_WITH_SET, Map.of("invalid-usernames", set)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SET_ORIGIN + ": ")
                .hasMessageContainingAll("'requestDefinition'", "own cases")
                .hasMessageEndingWith("at line 3, column 5, used at " + SUITE_ORIGIN + " line 10, column 9");
    }

    @Test
    void expand_rejectsATemplateOfAnotherKindInACasesList() {
        // given
        var suite = CREATE_WITH_SET.replace("template: invalid-usernames", "template: temp-user");

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("temp-user", TEMP_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'temp-user' holds requests, used in a cases list")
                .hasMessageEndingWith("at line 10, column 9");
    }

    @Test
    void expand_rejectsASetInTheCasesOfARequestInATemplatesList() {
        // then
        assertTemplateRejected(
                "requests:\n  - name: r\n    cases:\n      - template: invalid-usernames\n",
                "shared case set",
                "takes none");
    }

    @Test
    void expand_rejectsASetInTheCasesOfACallInATemplatesList() {
        // given
        var outer = "requests:\n  - template: read-user\n    cases:\n      - template: people\n";
        var people = "cases:\n  - name: alice\n    args:\n      id: alice\n";

        // then - the set is refused before it is looked up, in the outer template, used at the suite's call
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: outer\n",
                        Map.of("outer", outer, "read-user", READ_USER, "people", people)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/templates/outer.brat-template.yaml: ")
                .hasMessageContainingAll("shared case set", "takes none")
                .hasMessageEndingWith("at line 4, column 9, used at " + SUITE_ORIGIN + " line 3, column 5");
    }

    @Test
    void expand_rejectsACasesListASetLeavesEmpty() {
        // given
        var suite = """
                name: users
                requests:
                  - name: create
                    cases:
                      - template: nothing
                """;

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("nothing", "cases: []\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'cases' holds no case")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void expand_countsTheValuesASetsSubstitutionProducesTowardTheLimit() {
        // given - a set of 1,000 cases, each holding an arg of 1,000 values: past the limit at the set's call
        var set = new StringBuilder("args:\n  x: " + flowList(999) + "\ncases:\n");
        for (var i = 0; i < 1_000; i++) {
            set.append("  - name: c").append(i).append("\n    args:\n      v: \"{{x}}\"\n");
        }
        var suite = "name: users\nrequests:\n  - name: r\n    cases:\n      - template: many\n";

        // then
        assertThatThrownBy(() -> expandWith(suite, Map.of("many", set.toString())))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000")
                .hasMessageEndingWith("at line 5, column 9");
    }

    @Test
    void expand_rejectsAnItemOfASetThatIsNoMappingAsACaseInTheSet() {
        // given
        var set = "cases:\n  - just text\n";

        // then
        assertThatThrownBy(() -> expandWith(CREATE_WITH_SET, Map.of("invalid-usernames", set)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SET_ORIGIN + ": ")
                .hasMessageContaining("A case must be a mapping")
                .hasMessageEndingWith("at line 2, column 5, used at " + SUITE_ORIGIN + " line 10, column 9");
    }

    @Test
    void expand_passesArgsToASetASetLists() {
        // given
        var inner = "args:\n  value:\ncases:\n  - name: \"is {{value}}\"\n    args:\n      username: \"{{value}}\"\n";
        var outer = "cases:\n  - template: inner\n    args:\n      value: x\n";
        var suite = CREATE_WITH_SET.replace("template: invalid-usernames", "template: outer");

        // when
        var result = expandWith(suite, Map.of("outer", outer, "inner", inner));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("create [is x]", "create [taken]");
    }

    @Test
    void expand_rejectsASubSuitesTemplateInARequestsList() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: flow\n",
                        Map.of("flow", "subSuites:\n  - name: inner\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'flow' holds subSuites, used in a requests list");
    }

    // ---------- cases on a call ----------

    private static final String READ_USER = """
            args:
              id:
              role: reader
            requests:
              - name: "read {{id}}"
                requestDefinition:
                  url: "http://x/user/{{id}}"
                  headers:
                    X-Role: "{{role}}"
            """;

    private static final String CALL_WITH_CASES = """
            name: users
            requests:
              - template: read-user
                args:
                  id: alice
                cases:
                  - name: as admin
                    args:
                      role: admin
                  - name: as reader
            """;

    @Test
    void expand_expandsACallsCasesWithEachCasesArgsOverTheCalls() {
        // when
        var result = expandWith(CALL_WITH_CASES, Map.of("read-user", READ_USER));

        // then
        assertThat(namesOf(result.root(), "/requests"))
                .containsExactly("read alice [as admin]", "read alice [as reader]");
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(headersOf(requests.get(0))).containsEntry("X-Role", "admin");
        assertThat(headersOf(requests.get(1))).containsEntry("X-Role", "reader");
    }

    @Test
    void expand_letsEveryCaseGiveARequiredArgTheCallLeavesOut() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: read-user
                    cases:
                      - name: first
                        args:
                          id: alice
                      - name: second
                        args:
                          id: bob
                """, Map.of("read-user", READ_USER));

        // then
        assertThat(namesOf(result.root(), "/requests")).containsExactly("read alice [first]", "read bob [second]");
    }

    @Test
    void expand_rejectsARequiredArgNeitherTheCallNorACaseGivesNamingTheCase() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: users
                        requests:
                          - template: read-user
                            cases:
                              - name: first
                                args:
                                  id: alice
                              - name: second
                        """, Map.of("read-user", READ_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'id'", "'second'")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_rejectsACasesArgTheTemplateDoesNotDeclareAtTheArg() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: users
                        requests:
                          - template: read-user
                            args:
                              id: alice
                            cases:
                              - name: first
                                args:
                                  rol: admin
                        """, Map.of("read-user", READ_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'rol' is not an arg of 'read-user'")
                .hasMessageEndingWith("at line 9, column 11");
    }

    @Test
    void expand_mergesTheCallSiteKeysThenEachCasesKeys() {
        // when
        var result = expandWith("""
                name: users
                requests:
                  - template: read-user
                    args:
                      id: alice
                    requestDefinition:
                      method: GET
                    cases:
                      - name: head
                        requestDefinition:
                          method: HEAD
                      - name: get
                """, Map.of("read-user", READ_USER));

        // then
        var requests = (List<?>) ((Map<?, ?>) result.root()).get("requests");
        assertThat(((Map<?, ?>) ((Map<?, ?>) requests.get(0)).get("requestDefinition")).get("method"))
                .isEqualTo("HEAD");
        assertThat(((Map<?, ?>) ((Map<?, ?>) requests.get(1)).get("requestDefinition")).get("method"))
                .isEqualTo("GET");
    }

    @Test
    void expand_rejectsCasesOnATemplateOfSeveralRequestsAtCases() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: users\nrequests:\n  - template: temp-user\n    cases:\n      - name: a\n",
                        Map.of("temp-user", TEMP_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'cases'", "'temp-user'", "2")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void expand_placesACallsTemplateValuesUsedAtTheCallThenInTheCase() {
        // when
        var result = expandWith(CALL_WITH_CASES, Map.of("read-user", READ_USER));

        // then
        assertThat(result.positions().at("/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(7, 7)
                        .inFile("file:/work/api/templates/read-user.brat-template.yaml")
                        .via(TemplateExpander.USED, new SourcePosition(3, 5))
                        .via(TemplateExpander.IN_CASE + " 'as admin'", new SourcePosition(7, 9)));
    }

    // ---------- suite templates ----------

    private static final String CRUD_ORIGIN = "file:/work/api/templates/crud.brat-template.yaml";

    private static final String CRUD = """
            args:
              resource:
              checks: no-checks
            subSuites:
              - name: "{{resource}} lifecycle"
                auth:
                  type: bearer
                  args:
                    token: t
                setVars:
                  tenant: acme
                requests:
                  - name: create
                    requestDefinition:
                      url: "http://x/{{resource}}"
                  - name: read
                    responseActions:
                      assertions:
                        - template: "{{checks}}"
            """;

    private static final String CALLS_CRUD = """
            name: shop
            subSuites:
              - template: crud
                args:
                  resource: orders
              - template: crud
                args:
                  resource: invoices
                  checks: problem-json
            """;

    private static final String TWO_SUITES = "subSuites:\n  - name: a\n  - name: b\n";

    /** The templates a call of {@code crud} reaches. */
    private static Map<String, String> crudTemplates() {
        return Map.of("crud", CRUD, "no-checks", "assertions: []\n", "problem-json", PROBLEM_JSON);
    }

    @Test
    void expand_splicesASubSuitesTemplatesSuitesWhereTheCallWas() {
        // when
        var result = expandWith(CALLS_CRUD, crudTemplates());

        // then
        assertThat(namesOf(result.root(), "/subSuites")).containsExactly("orders lifecycle", "invoices lifecycle");
        assertThat(namesOf(result.root(), "/subSuites/0/requests")).containsExactly("create", "read");
    }

    @Test
    void expand_expandsTheCallsInASuiteTemplatesSuitesTakingANameFromAnArg() {
        // when
        var result = expandWith(CALLS_CRUD, crudTemplates());

        // then - the hook defaults to a template of no assertions
        assertThat((List<?>) nodeAt(result.root(), "/subSuites/0/requests/1/responseActions/assertions"))
                .isEmpty();
        assertThat((List<?>) nodeAt(result.root(), "/subSuites/1/requests/1/responseActions/assertions"))
                .hasSize(2);
    }

    @Test
    void expand_splicesIntoTheSubSuitesOfASubSuiteAtAnyDepth() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: outer
                    subSuites:
                      - template: crud
                        args:
                          resource: orders
                """, crudTemplates());

        // then
        assertThat(namesOf(result.root(), "/subSuites/0/subSuites")).containsExactly("orders lifecycle");
    }

    @Test
    void expand_removesASubSuitesCallToATemplateWhoseListIsEmpty() {
        // when
        var result = expandWith(
                "name: shop\nsubSuites:\n  - name: before\n  - template: nothing\n",
                Map.of("nothing", "subSuites: []\n"));

        // then
        assertThat(namesOf(result.root(), "/subSuites")).containsExactly("before");
    }

    @Test
    void expand_rejectsARequestsTemplateInASubSuitesList() {
        // then
        assertThatThrownBy(() ->
                        expandWith("name: shop\nsubSuites:\n  - template: temp-user\n", Map.of("temp-user", TEMP_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'temp-user' holds requests, used in a subSuites list")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_mergesCallSiteKeysOverTheOneSuiteReplacingAnAuthThatNamesItsType() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - template: crud
                    args:
                      resource: orders
                    auth:
                      type: none
                    setVars:
                      region: eu
                """, crudTemplates());

        // then
        var suite = mapOf(nodeAt(result.root(), "/subSuites/0"));
        assertThat(suite.get("auth")).isEqualTo(Map.of("type", "none"));
        assertThat(suite.get("setVars")).isEqualTo(Map.of("tenant", "acme", "region", "eu"));
    }

    @Test
    void expand_mergesAnAuthThatDoesNotNameItsTypeIntoTheSuitesKeyByKey() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - template: crud
                    args:
                      resource: orders
                    auth:
                      args:
                        token: u
                """, crudTemplates());

        // then
        assertThat(nodeAt(result.root(), "/subSuites/0/auth"))
                .isEqualTo(Map.of("type", "bearer", "args", Map.of("token", "u")));
    }

    @Test
    void expand_rejectsCallSiteKeysBesideASuiteTemplateOfTwoSuites() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: shop\nsubSuites:\n  - template: two\n    name: x\n", Map.of("two", TWO_SUITES)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'name' beside 'template'", "one sub-suite", "'two' expands to 2")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void expand_placesASuiteTemplatesValuesInItsFileUsedAtTheCall() {
        // when
        var result = expandWith(CALLS_CRUD, crudTemplates());

        // then
        assertThat(result.positions().at("/subSuites/0/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(15, 11)
                        .inFile(CRUD_ORIGIN)
                        .via(TemplateExpander.USED, new SourcePosition(3, 5)));
    }

    @Test
    void expand_rejectsANestedNameBuiltFromAnArgThatNamesNoTemplateWhereTheArgWasWritten() {
        // given
        var document = YamlComposer.compose(
                "name: shop\nsubSuites:\n  - template: crud\n    args:\n      resource: orders\n"
                        + "      checks: missing-checks\n",
                YamlLimits.SUITE);
        var source = source(crudTemplates());

        // then - the name is a whole value, so it is placed where the caller wrote it
        assertThatThrownBy(() -> TemplateExpander.expand(document, source, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("No template 'missing-checks'")
                .hasMessageEndingWith("at line 6, column 7");
    }

    @Test
    void expand_countsTheValuesOfASplicedSuiteTowardTheLimit() {
        // given - each call gives a sub-suite of 1,002 values: the 999th call passes the limit
        var template = "args:\n  x: " + flowList(999) + "\nsubSuites:\n  - name: big\n    requests: \"{{x}}\"\n";
        var suite = new StringBuilder("name: shop\nsubSuites:\n");
        for (var i = 0; i < 999; i++) {
            suite.append("  - template: big\n");
        }

        // then
        assertThatThrownBy(() -> expandWith(suite.toString(), Map.of("big", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000")
                .hasMessageEndingWith("at line 1001, column 5");
    }

    // ---------- cases on suites ----------

    private static final String LOB = """
            name: shop
            subSuites:
              - name: order flow
                auth:
                  type: bearer
                  args:
                    token: t
                requests:
                  - name: create
                    requestDefinition:
                      url: "http://x/{{lob}}/orders"
                      body:
                        json: "{{orderBody}}"
                cases:
                  - name: retail
                    args:
                      lob: retail
                      orderBody:
                        customerId: C-1
                    defaults:
                      http:
                        headers:
                          X-LOB: retail
                  - name: corporate
                    args:
                      lob: corporate
                      orderBody:
                        companyId: K-7
                    auth:
                      type: none
            """;

    @Test
    void expand_rejectsCasesOnTheRootSuiteSayingToPutItInSubSuites() {
        // then
        assertThatThrownBy(() -> expandWith("name: shop\ncases:\n  - name: a\n", Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContainingAll("root suite runs once", "'subSuites'")
                .hasMessageEndingWith("at line 2, column 1");
    }

    @Test
    void expand_replacesASubSuiteWithCasesByOneSuitePerCaseNamedAfterIt() {
        // when
        var result = expandWith(LOB, Map.of());

        // then
        assertThat(namesOf(result.root(), "/subSuites"))
                .containsExactly("order flow [retail]", "order flow [corporate]");
        assertThat(mapOf(nodeAt(result.root(), "/subSuites/0"))).doesNotContainKey("cases");
    }

    @Test
    void expand_substitutesEachCasesArgsThroughoutTheSubSuite() {
        // when
        var result = expandWith(LOB, Map.of());

        // then
        var corporate = nodeAt(result.root(), "/subSuites/1/requests/0");
        assertThat(nodeAt(corporate, "/requestDefinition/url")).isEqualTo("http://x/corporate/orders");
        assertThat(jsonBodyOf(corporate)).isEqualTo(Map.of("companyId", "K-7"));
    }

    @Test
    void expand_mergesEachCasesKeysOverTheSubSuiteReplacingAnAuthThatNamesItsType() {
        // when
        var result = expandWith(LOB, Map.of());

        // then
        var retail = mapOf(nodeAt(result.root(), "/subSuites/0"));
        var corporate = mapOf(nodeAt(result.root(), "/subSuites/1"));
        assertThat(retail.get("defaults")).isEqualTo(Map.of("http", Map.of("headers", Map.of("X-LOB", "retail"))));
        assertThat(retail.get("auth")).isEqualTo(Map.of("type", "bearer", "args", Map.of("token", "t")));
        assertThat(corporate.get("auth")).isEqualTo(Map.of("type", "none"));
    }

    @Test
    void expand_keepsARemoveInASuiteCasesDefaultsThatFindsNothingForTheDefaultsItInherits() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: flow
                    cases:
                      - name: no tenant
                        defaults:
                          http:
                            headers:
                              X-Tenant: !remove
                """, Map.of());

        // then
        assertThat(nodeAt(result.root(), "/subSuites/0/defaults/http/headers"))
                .isEqualTo(Map.of("X-Tenant", RemoveMarker.INSTANCE));
    }

    @Test
    void expand_placesASubSuitesValuesInEachCaseAndItsNameAtTheCasesName() {
        // when
        var result = expandWith(LOB, Map.of());

        // then
        var retail = new SourcePosition(15, 9);
        assertThat(result.positions().at("/subSuites/0/requests/0/requestDefinition/url"))
                .hasValue(new SourcePosition(11, 11).via(TemplateExpander.IN_CASE + " 'retail'", retail));
        assertThat(result.positions().at("/subSuites/0/name")).hasValue(retail);
        assertThat(result.positions().at("/subSuites/1/auth/type")).hasValue(new SourcePosition(30, 11));
    }

    @Test
    void expand_expandsTheCallsInASubSuiteWithCasesWithEachCasesValues() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: flow
                    requests:
                      - template: "{{kind}}-user"
                    cases:
                      - name: temp
                        args:
                          kind: temp
                """, Map.of("temp-user", TEMP_USER));

        // then
        assertThat(namesOf(result.root(), "/subSuites/0/requests")).containsExactly("create user", "delete user");
    }

    @Test
    void expand_expandsACallThatASuiteCasesKeysBring() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: flow
                    requests:
                      - name: own
                    cases:
                      - name: templated
                        requests:
                          - template: temp-user
                      - name: plain
                """, Map.of("temp-user", TEMP_USER));

        // then - a list in a case replaces the sub-suite's whole
        assertThat(namesOf(result.root(), "/subSuites/0/requests")).containsExactly("create user", "delete user");
        assertThat(namesOf(result.root(), "/subSuites/1/requests")).containsExactly("own");
    }

    @Test
    void expand_expandsASuiteCallsCasesWithEachCasesArgsAndKeys() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - template: crud
                    cases:
                      - name: orders
                        args:
                          resource: orders
                      - name: invoices
                        args:
                          resource: invoices
                        setVars:
                          tenant: other
                """, crudTemplates());

        // then
        assertThat(namesOf(result.root(), "/subSuites"))
                .containsExactly("orders lifecycle [orders]", "invoices lifecycle [invoices]");
        assertThat(nodeAt(result.root(), "/subSuites/1/setVars")).isEqualTo(Map.of("tenant", "other"));
    }

    @Test
    void expand_rejectsCasesOnASuiteTemplateOfTwoSuitesAtCases() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: shop\nsubSuites:\n  - template: two\n    cases:\n      - name: a\n",
                        Map.of("two", TWO_SUITES)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'cases'", "one sub-suite", "'two'", "2")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void expand_rejectsArgsOnTheCasesOfARequestInASubSuiteWithCases() {
        // then - the sub-suite is the template here, and its cases' args fill its placeholders
        assertThatThrownBy(() -> expandWith("""
                        name: shop
                        subSuites:
                          - name: "flow {{lob}}"
                            requests:
                              - name: read
                                cases:
                                  - name: a
                                    args:
                                      id: 1
                            cases:
                              - name: retail
                                args:
                                  lob: retail
                        """, Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'args'", "cases change the request with keys")
                .hasMessageContaining("at line 8, column 13");
    }

    @Test
    void expand_rejectsASetInTheCasesOfARequestInASubSuiteWithCases() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: shop
                        subSuites:
                          - name: "flow {{lob}}"
                            requests:
                              - name: read
                                cases:
                                  - template: invalid-usernames
                            cases:
                              - name: retail
                                args:
                                  lob: retail
                        """, Map.of("invalid-usernames", INVALID_USERNAMES)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("shared case set", "takes none")
                .hasMessageContaining("at line 7, column 13");
    }

    @Test
    void expand_rejectsAPlaceholderOfAnInnerRequestThatNoSuiteCaseGives() {
        // then - every placeholder in the sub-suite is its cases' to fill, the inner request's cases' too
        assertThatThrownBy(() -> expandWith("""
                        name: shop
                        subSuites:
                          - name: flow
                            requests:
                              - name: read
                                requestDefinition:
                                  url: "http://x/{{id}}"
                                cases:
                                  - name: a
                            cases:
                              - name: retail
                        """, Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'{{id}}'", "case 'retail'", "placeholder of the sub-suite")
                .hasMessageEndingWith("at line 7, column 11");
    }

    @Test
    void expand_rejectsASuiteCasesArgThatNoPlaceholderInTheSubSuiteUses() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: shop\nsubSuites:\n  - name: flow\n    cases:\n      - name: a\n        args:\n"
                                + "          x: 1\n",
                        Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'x' of case 'a'", "no placeholder in the sub-suite")
                .hasMessageEndingWith("at line 7, column 11");
    }

    @Test
    void expand_rejectsASubSuiteWithCasesAndNoName() {
        // then
        assertThatThrownBy(() ->
                        expandWith("name: shop\nsubSuites:\n  - requests: []\n    cases:\n      - name: a\n", Map.of()))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("A sub-suite with 'cases' needs a 'name'")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void expand_rejectsCasesOnAnAssertionsCall() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: shop
                        requests:
                          - name: read
                            responseActions:
                              assertions:
                                - template: problem-json
                                  cases:
                                    - name: a
                        """, Map.of("problem-json", PROBLEM_JSON)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("cases make requests or sub-suites")
                .hasMessageEndingWith("at line 7, column 11");
    }

    @Test
    void expand_splicesASetIntoTheCasesOfASubSuite() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: signup
                    requests:
                      - name: create
                        requestDefinition:
                          url: "http://x/{{username}}"
                    cases:
                      - template: invalid-usernames
                """, Map.of("invalid-usernames", INVALID_USERNAMES));

        // then
        assertThat(namesOf(result.root(), "/subSuites")).containsExactly("signup [empty]", "signup [blank]");
        assertThat(nodeAt(result.root(), "/subSuites/1/requests/0/requestDefinition/url"))
                .isEqualTo("http://x/   ");
    }

    @Test
    void expand_countsTheValuesOfEachSuiteACaseMakesTowardTheLimit() {
        // given - each case copies a sub-suite of 1,000 values: the 1,001st case passes the limit
        var suite = new StringBuilder("name: shop\nsubSuites:\n  - name: flow\n    items: " + flowList(997) + "\n");
        suite.append("    cases:\n");
        for (var i = 0; i <= TemplateExpander.MAX_VALUES / 1_000; i++) {
            suite.append("      - name: c").append(i).append('\n');
        }
        var document = YamlComposer.compose(suite.toString(), YamlLimits.SUITE);

        // then
        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("1000000")
                .hasMessageEndingWith("at line 1006, column 9");
    }

    @Test
    void expand_warnsAboutAPlaceholderInASuiteCaseButNotInTheSubSuiteItFillsIn() {
        // given
        var document = YamlComposer.compose("""
                name: shop
                subSuites:
                  - name: "flow {{lob}}"
                    cases:
                      - name: a
                        setVars:
                          note: "{{literal}}"
                        args:
                          lob: a
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings)
                .singleElement()
                .satisfies(warning -> assertThat(warning)
                        .contains("'{{literal}}' is sent as written")
                        .endsWith("at line 7, column 11"));
    }

    @Test
    void expand_warnsAboutAFunctionArgOncePerSuiteCaseNamingTheSubSuite() {
        // given
        var document = YamlComposer.compose("""
                name: shop
                subSuites:
                  - name: flow
                    setVars:
                      a: "{{id}}"
                      b: "{{id}}"
                    cases:
                      - name: one
                        args:
                          id: "${__uuid}"
                      - name: two
                        args:
                          id: "${__uuid}"
                """, YamlLimits.SUITE);
        var warnings = new ArrayList<String>();

        // when
        TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings)
                .filteredOn(warning -> warning.contains("function call"))
                .hasSize(2)
                .allSatisfy(warning -> assertThat(warning).contains("'id'", "2 places of the sub-suite"));
    }

    @Test
    void expand_rejectsArgsOnTheCasesOfACallInASubSuiteWithCases() {
        // then
        assertThatThrownBy(() -> expandWith("""
                        name: shop
                        subSuites:
                          - name: "flow {{lob}}"
                            requests:
                              - template: read-user
                                cases:
                                  - name: a
                                    args:
                                      id: alice
                            cases:
                              - name: retail
                                args:
                                  lob: retail
                        """, Map.of("read-user", READ_USER)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'args'", "cases change the request with keys")
                .hasMessageContaining("at line 8, column 13");
    }

    @Test
    void expand_expandsASubSuiteWithCasesInsideASubSuiteWithCasesWithItsKeys() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: "{{lob}}"
                    subSuites:
                      - name: inner
                        requests:
                          - name: "read {{lob}}"
                        cases:
                          - name: a
                          - name: b
                            setVars:
                              x: "{{lob}}"
                    cases:
                      - name: retail
                        args:
                          lob: retail
                """, Map.of());

        // then - the inner cases change keys only, and the outer case fills the placeholders in them
        assertThat(namesOf(result.root(), "/subSuites")).containsExactly("retail [retail]");
        assertThat(namesOf(result.root(), "/subSuites/0/subSuites")).containsExactly("inner [a]", "inner [b]");
        assertThat(namesOf(result.root(), "/subSuites/0/subSuites/0/requests")).containsExactly("read retail");
        assertThat(nodeAt(result.root(), "/subSuites/0/subSuites/1/setVars")).isEqualTo(Map.of("x", "retail"));
    }

    @Test
    void expand_replacesASuitesSkipConditionWholeWhenACaseNamesItsFunc() {
        // when
        var result = expandWith("""
                name: shop
                subSuites:
                  - name: flow
                    skipCondition:
                      a: "${env.x}"
                      func: isEqualTo
                      b: "1"
                    cases:
                      - name: other
                        skipCondition:
                          func: isBlank
                          a: "${env.y}"
                      - name: partial
                        skipCondition:
                          b: "2"
                """, Map.of());

        // then
        assertThat(nodeAt(result.root(), "/subSuites/0/skipCondition"))
                .isEqualTo(Map.of("func", "isBlank", "a", "${env.y}"));
        assertThat(nodeAt(result.root(), "/subSuites/1/skipCondition"))
                .isEqualTo(Map.of("a", "${env.x}", "func", "isEqualTo", "b", "2"));
    }

    @Test
    void expand_rejectsANestedNameBuiltFromAnArgThatIsNotAValidName() {
        // then
        assertThatThrownBy(() -> expandWith(
                        "name: shop\nsubSuites:\n  - template: crud\n    args:\n      resource: orders\n"
                                + "      checks: ../evil\n",
                        crudTemplates()))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContaining("'../evil' is not a valid template name")
                .hasMessageEndingWith("at line 6, column 7");
    }

    @Test
    void expand_rejectsANestedNameBuiltFromAnArgThatMakesACycleShowingTheChain() {
        // given - the outer call passes its own name, which its template then calls
        var outer = "args:\n  next:\nrequests:\n  - template: \"{{next}}\"\n    args:\n      next: x\n";

        // then
        assertThatThrownBy(() -> expandWith(
                        "name: shop\nrequests:\n  - template: outer\n    args:\n      next: outer\n",
                        Map.of("outer", outer)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'outer' uses itself: outer → outer");
    }

    // ---------- subtree ----------

    @Test
    void subtree_returnsThePointersEntryThenEverythingUnderIt() {
        // given
        var index = new TreeMap<String, SourcePosition>(Map.of(
                "/a", new SourcePosition(1, 1),
                "/a/b", new SourcePosition(2, 3),
                "/a/b/0", new SourcePosition(3, 5),
                "/c", new SourcePosition(4, 1)));

        // when
        var result = TemplateExpander.subtree(index, "/a");

        // then
        assertThat(result).containsOnlyKeys("/a", "/a/b", "/a/b/0");
    }

    @Test
    void subtree_leavesOutAPointerThatOnlySharesThePrefix() {
        // given
        var index = new TreeMap<String, SourcePosition>(Map.of(
                "/a/1", new SourcePosition(1, 1),
                "/a/1/x", new SourcePosition(2, 1),
                "/a/10", new SourcePosition(3, 1),
                "/a/1x", new SourcePosition(4, 1)));

        // when
        var result = TemplateExpander.subtree(index, "/a/1");

        // then
        assertThat(result).containsOnlyKeys("/a/1", "/a/1/x");
    }

    @Test
    void subtree_returnsWhatIsUnderAPointerWithNoEntryOfItsOwn() {
        // given
        var index = new TreeMap<String, SourcePosition>(
                Map.of("/a/b", new SourcePosition(2, 3), "/c", new SourcePosition(4, 1)));

        // when
        var result = TemplateExpander.subtree(index, "/a");

        // then
        assertThat(result).containsOnlyKeys("/a/b");
    }

    @Test
    void subtree_returnsTheWholeIndexForTheRoot() {
        // given
        var index = new TreeMap<String, SourcePosition>(
                Map.of("", new SourcePosition(1, 1), "/a", new SourcePosition(2, 1)));

        // when
        var result = TemplateExpander.subtree(index, "");

        // then
        assertThat(result).containsOnlyKeys("", "/a");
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
                        new SourceDocument(content, "file:/work/api/templates/" + name + ".brat-template.yaml"));
    }

    /**
     * Expands {@code suite}, whose calls use the templates of {@code templates}.
     *
     * @param suite the suite document
     * @param templates content by name
     * @return the expanded document
     */
    private static YamlDocument expandWith(String suite, Map<String, String> templates) {
        return TemplateExpander.expand(YamlComposer.compose(suite, YamlLimits.SUITE), source(templates), SUITE_ORIGIN);
    }

    /**
     * {@code node}, a mapping of the expanded tree, typed for assertions on its entries.
     *
     * @param node a mapping
     * @return the same mapping
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object node) {
        return (Map<String, Object>) node;
    }

    /**
     * Asserts that a suite whose one request, with {@code url: "http://x/{{v}}"} on line 5, holds
     * {@code cases:} followed by {@code casesText} is rejected with an error in the suite.
     *
     * @param casesText what follows {@code cases:} on line 6, its first line included
     * @param where how the message ends
     * @param fragments what the message must contain
     */
    private static void assertCasesRejected(String casesText, String where, String... fragments) {
        var document = YamlComposer.compose(
                "name: users\nrequests:\n  - name: r\n    requestDefinition:\n      url: \"http://x/{{v}}\"\n"
                        + "    cases:" + casesText,
                YamlLimits.SUITE);

        assertThatThrownBy(() -> TemplateExpander.expand(document, TemplateSource.NONE, SUITE_ORIGIN))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith(SUITE_ORIGIN + ": ")
                .hasMessageContainingAll(fragments)
                .hasMessageEndingWith(where);
    }

    /**
     * The {@code b} operand of each assertion of a list.
     *
     * @param assertions an assertions list of the expanded tree
     * @return each assertion's {@code b}, in order
     */
    private static List<Object> operandsB(Object assertions) {
        return ((List<?>) assertions)
                .stream()
                        .<Object>map(assertion -> ((Map<?, ?>) assertion).get("b"))
                        .toList();
    }

    /**
     * The {@code json} body of {@code request}.
     *
     * @param request a request of the expanded tree
     * @return its {@code requestDefinition.body.json}
     */
    private static Object jsonBodyOf(Object request) {
        var definition = (Map<?, ?>) ((Map<?, ?>) request).get("requestDefinition");
        return ((Map<?, ?>) definition.get("body")).get("json");
    }

    /**
     * The headers of {@code request}.
     *
     * @param request a request of the expanded tree
     * @return its {@code requestDefinition.headers}
     */
    private static Map<String, Object> headersOf(Object request) {
        return mapOf(((Map<?, ?>) ((Map<?, ?>) request).get("requestDefinition")).get("headers"));
    }

    /**
     * The {@code a} operand of each assertion of a list.
     *
     * @param assertions an assertions list of the expanded tree
     * @return each assertion's {@code a}, in order
     */
    private static List<Object> operandsOf(Object assertions) {
        return ((List<?>) assertions)
                .stream()
                        .<Object>map(assertion -> ((Map<?, ?>) assertion).get("a"))
                        .toList();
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
        return ((List<?>) nodeAt(root, pointer))
                .stream()
                        .<Object>map(request -> ((Map<?, ?>) request).get("name"))
                        .toList();
    }

    /**
     * The node at {@code pointer} in {@code root}.
     *
     * @param root a tree
     * @param pointer a JSON Pointer made of keys and indices, not {@code ""}
     * @return the node there
     */
    private static Object nodeAt(Object root, String pointer) {
        Object node = root;
        for (var token : pointer.substring(1).split("/")) {
            node = node instanceof List<?> list ? list.get(Integer.parseInt(token)) : ((Map<?, ?>) node).get(token);
        }
        return node;
    }

    // ---------- patterns ----------

    private static final String CALLS_CHECK = """
            name: users
            requests:
              - name: read
                responseActions:
                  assertions:
                    - template: check
                      args:
                        expect: %s
            """;

    private static Object firstB(YamlDocument document) {
        return YamlTreeUtils.first(document.root(), value -> value instanceof Map<?, ?> map && map.containsKey("b"))
                .map(match -> ((Map<?, ?>) match.value()).get("b"))
                .orElseThrow();
    }

    private static YamlDocument checkedWith(String expect, String b) {
        return TemplateExpander.expand(
                YamlComposer.compose(CALLS_CHECK.formatted(expect), YamlLimits.SUITE),
                source(Map.of("check", "args:\n  expect:\nassertions:\n  - func: matchesShape\n    b: " + b + "\n")),
                SUITE_ORIGIN);
    }

    @Test
    void expand_putsAPatternGivenAsAnArgWhereItsPlaceholderIs() {
        // when
        var result = checkedWith("!is uuid", "{ id: \"{{expect}}\" }");

        // then
        assertThat(firstB(result)).isEqualTo(Map.of("id", new ShapePattern(Kind.IS, "uuid")));
    }

    @Test
    void expand_substitutesInsideAPattern() {
        // when
        var kind = checkedWith("uuid", "!is \"{{expect}}\"");
        var nested = checkedWith("5", "!each [{ n: \"{{expect}}\", text: \"no {{expect}}\" }]");

        // then
        assertThat(firstB(kind)).isEqualTo(new ShapePattern(Kind.IS, "uuid"));
        assertThat(firstB(nested))
                .isEqualTo(new ShapePattern(Kind.EACH, List.of(Map.of("n", new BigDecimal("5"), "text", "no 5"))));
    }

    @Test
    void expand_substitutesWhatAFuncOfAPatternComparesWith() {
        // when
        var result = checkedWith("5", "!is [number, greaterThan: \"{{expect}}\"]");

        // then
        assertThat(firstB(result))
                .isEqualTo(new ShapePattern(Kind.IS, List.of("number", Map.of("greaterThan", new BigDecimal("5")))));
    }

    @Test
    void expand_placesTheValuesOfAPatternWhereTheyWereWritten() {
        // when
        var given = checkedWith("!each [!is uuid]", "\"{{expect}}\"");
        var written = checkedWith("5", "!each [!is uuid]");

        // then
        var pointer = "/requests/0/responseActions/assertions/0/b/0";
        assertThat(given.positions().at(pointer)).map(SourcePosition::line).contains(8);
        assertThat(given.positions().at(pointer)).map(SourcePosition::file).isEmpty();
        assertThat(written.positions().at(pointer))
                .map(SourcePosition::file)
                .contains("file:/work/api/templates/check.brat-template.yaml");
    }

    @Test
    void expand_rejectsAPatternInsideText() {
        // when / then
        assertThatThrownBy(() -> checkedWith("!is uuid", "\"x {{expect}}\""))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'expect' holds a pattern");
    }

    @Test
    void expand_checksThePlaceholdersInsideAPattern() {
        // when / then
        assertThatThrownBy(() -> checkedWith("x", "!each [\"{{expcet}}\"]"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("{{expcet}}");
        assertThatThrownBy(() -> checkedWith("x", "!is {{expect}}"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("quoted");
    }

    @Test
    void expand_warnsAboutAPlaceholderInsideAPatternOfTheSuite() {
        // given
        var warnings = new ArrayList<String>();
        var document =
                YamlComposer.compose("skipCondition: { func: matchesShape, b: !each [\"{{x}}\"] }\n", YamlLimits.SUITE);

        // when
        TemplateExpander.expand(document, TemplateSource.NONE, IncludeSource.NONE, SUITE_ORIGIN, warnings::add);

        // then
        assertThat(warnings)
                .singleElement()
                .satisfies(warning -> assertThat(warning).contains("'{{x}}' is sent as written"));
    }
}
