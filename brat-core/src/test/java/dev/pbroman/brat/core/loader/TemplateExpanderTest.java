/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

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
    void expand_rejectsATemplateDeclaringArgs() {
        // then
        assertTemplateRejected("args:\n  user:\n" + TEMP_USER, "'args'");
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
