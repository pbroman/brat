/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;
import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.data.AssertionSeverity;
import dev.pbroman.brat.core.data.ConfigData;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.ShapePattern;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.exception.BratException;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static dev.pbroman.brat.core.util.Constants.HTTP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuiteLoaderTest {

    private final SuiteLoader underTest = SuiteLoader.httpOnly();

    // ---------- the happy path ----------

    @Test
    void load_bindsTheWholeDocument() {
        // given
        var yaml = """
                name: order api
                constants:
                  contentType: application/json
                requests:
                  - name: create an order
                    id: order-create
                    requestDefinition:
                      url: "${env.baseUrl}/orders"
                      method: POST
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.name()).isEqualTo("order api");
        assertThat(suite.constants()).containsEntry("contentType", "application/json");
        assertThat(suite.requests())
                .singleElement()
                .satisfies(r -> assertThat(r.id()).isEqualTo("order-create"));
    }

    @Test
    void load_acceptsAnEnumInAnyCase() {
        // given - the suite-author doc writes `phase: setup`, the assertions doc writes `severity: WARN`
        var lower = underTest.load("name: s\nrequests:\n  - name: r\n    phase: teardown\n");
        var upper = underTest.load("name: s\nrequests:\n  - name: r\n    phase: TEARDOWN\n");

        // then
        assertThat(lower.requests().getFirst().phase()).isEqualTo(Phase.TEARDOWN);
        assertThat(upper.requests().getFirst().phase()).isEqualTo(Phase.TEARDOWN);
    }

    @Test
    void load_rejectsAPhaseOnASuite() {
        // given - only requests take a phase
        var yaml = "name: s\nsubSuites:\n  - name: log in\n    phase: setup\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("phase");
    }

    // ---------- anchors, aliases, merge keys ----------

    @Test
    void load_resolvesAnchorsAndAliases() {
        // given - the inherited authoring pattern; the predecessor's own suites are built on it
        var yaml = """
                name: s
                constants:
                  base: &base http://localhost:8080
                  alsoBase: *base
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.constants()).containsEntry("alsoBase", "http://localhost:8080");
    }

    @Test
    void load_mergingThenOverridingIsNotADuplicateKey() {
        // given - the whole point of a merge key; the explicit value must win
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition: &defaults
                      url: http://x
                      method: GET
                  - name: r2
                    requestDefinition:
                      <<: *defaults
                      method: POST
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests()).hasSize(2);
    }

    // ---------- binding by protocol ----------

    @Test
    void load_bindsARequestDefinitionWithNoProtocolAsHttp() {
        // given - no HTTP suite gains a line for a key whose answer is the default
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x/y
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests().getFirst().requestDefinition()).isInstanceOf(HttpRequestDefinition.class);
    }

    @Test
    void load_bindsTheProtocolTheBlockDeclares() {
        // given - a loader wired for two protocols, which is what a plugin's handler produces
        var loader = new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class, "stub", StubDefinition.class), Set.of());
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      protocol: stub
                      target: somewhere
                """;

        // when
        var suite = loader.load(yaml);

        // then
        assertThat(suite.requests().getFirst().requestDefinition()).isInstanceOf(StubDefinition.class);
    }

    @Test
    void load_consumesProtocolRatherThanBindingIt() {
        // given - no definition type declares the key, and unknown keys are a load error, so a
        // protocol that reached the bound type would fail every request that named one
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      protocol: http
                      url: http://x/y
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(((HttpRequestDefinition) suite.requests().getFirst().requestDefinition()).getUrl())
                .isEqualTo("http://x/y");
    }

    @Test
    void load_rejectsAProtocolThisLoaderHasNoClassFor() {
        // given - authorable is the same set as executable, so this fails at load rather than at a cast
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      protocol: ftp
                      url: http://x/y
                """;

        // then - naming what this loader knows, since a hand-built one may know less than its runner
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("ftp")
                .hasMessageContaining("http");
    }

    @Test
    void load_rejectsARequestDefinitionThatIsNotAMapping() {
        // given - the block is where a protocol is read from, so it has to be one before anything else
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition: just a string
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("mapping");
    }

    @Test
    void load_rejectsAProtocolThatIsNotAString() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      protocol: [http]
                      url: http://x/y
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml)).isInstanceOf(BratException.class);
    }

    @Test
    void load_keepsThePositionOfAFailureInsideARequestDefinition() {
        // given - the deserializer runs inside the one convertValue call precisely so that Jackson's
        // own path still produces the pointer the position index is keyed by
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x/y
                      headers: not a mapping
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("headers")
                .hasMessageContaining("line 6");
    }

    @Test
    void load_keepsThePositionOfAnUnknownKeyInsideARequestDefinition() {
        // given - the chosen type's own unknown-key check must survive the delegation
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x/y
                      methd: GET
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("methd")
                .hasMessageContaining("line 6");
    }

    @Test
    void constructor_rejectsNullProtocols() {
        assertThatThrownBy(() -> new SuiteLoader(null, Set.of())).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_rejectsNullAuthTypes() {
        assertThatThrownBy(() -> new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class), null))
                .isInstanceOf(BratException.class);
    }

    /** A definition of a protocol core knows nothing about, to prove the lookup is not hardcoded. */
    public static final class StubDefinition extends ConfigData implements RequestDefinition {

        private final String target;

        @JsonCreator
        public StubDefinition(String target) {
            super(null);
            this.target = target;
        }

        public String getTarget() {
            return target;
        }

        @Override
        public String protocol() {
            return "stub";
        }
    }

    // ---------- structural rejections ----------

    @Test
    void load_rejectsATokenInConstantsNamingTheOriginAndTheKey() {
        // given - a ${...} in a constant would never be resolved, so it is refused rather than kept as text
        var yaml = """
                name: s
                constants:
                  db:
                    url: "${env.host}/db"
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml, "orders.brat.yaml"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("orders.brat.yaml")
                .hasMessageContaining("constants.db.url")
                .hasMessageNotContaining("env.host");
    }

    @Test
    void load_rejectsADuplicateKeyNamingItAndItsPosition() {
        // given
        var yaml = "name: s\ndescription: one\ndescription: two\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("description")
                .hasMessageContaining("line 3");
    }

    @Test
    void load_rejectsAnUnknownKey() {
        // given - binding nothing silently would let the request run with no assertions and pass green
        var yaml = """
                name: s
                requests:
                  - name: r
                    responsActions:
                      assertions: []
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("responsActions")
                .hasMessageContaining("line 4");
    }

    @Test
    void load_rejectsATimeoutInsideTheRequestDefinition() {
        // given - where timeout lived before it moved to the request; loading it would leave it read
        // by nothing, and the request would run on the default
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      timeout: "5000"
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("timeout");
    }

    @Test
    void load_rejectsAuthInsideTheRequestDefinition() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      auth:
                        type: none
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("auth");
    }

    @Test
    void load_bindsAuthOnARequest() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    auth:
                      type: bearer
                      args:
                        token: "${vars.token}"
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        var auth = suite.requests().getFirst().auth();
        assertThat(auth.getType()).isEqualTo("bearer");
        assertThat(auth.getArgs()).containsEntry("token", "${vars.token}");
    }

    @Test
    void load_bindsATimeoutOnTheRequest() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    timeout: "${vars.t}"
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests().getFirst().timeout()).isEqualTo("${vars.t}");
    }

    @Test
    void load_rejectsAValueOfTheWrongShape() {
        // given - a sequence where a single value belongs; the shape is the loader's business, the
        // value is not
        var yaml = """
                name: s
                requests:
                  - name: r
                    flowControl:
                      repeatUntil:
                        maxAttempts: [1, 2]
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("maxAttempts")
                .hasMessageContaining("line 6");
    }

    @Test
    void load_rejectsAValueOutsideItsEnumWithoutQuotingIt() {
        // given - Jackson's own message quotes the value back, which a suite file may not survive
        var secret = "s3cr3t-token-value";

        // then - the accepted values are safe to print, the authored one is not
        assertThatThrownBy(() -> underTest.load("name: s\nrequests:\n  - name: r\n    phase: " + secret + "\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("phase")
                .hasMessageContaining("SETUP")
                .hasMessageNotContaining(secret);
    }

    @Test
    void load_reportsAFailureRaisedWhileBindingAValue() {
        // given - two spellings of one HTTP header; the data type rejects it in its constructor, and
        // only the loader can say where it was written
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        Content-Type: application/json
                        content-type: text/plain
                """;

        // then - the constructor's own words, not Jackson's wrapper around them
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("content-type")
                .hasMessageContaining("line");
    }

    // ---------- naming the parent of a value of the wrong shape ----------

    @Test
    void load_namesTheParentOfAMisIndentedKey() {
        // given - 'body' one level too deep, so it binds as a header holding a mapping
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        Accept: application/json
                        body:
                          raw: x
                """;

        // then - the parent is what says it landed in the wrong place
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'body' under 'headers' is not a String")
                .hasMessageContaining("line 8, column 9");
    }

    @Test
    void load_skipsAListPositionWhenNamingTheParent() {
        // given - the pointer is /requests/0/phase
        var yaml = "name: s\nrequests:\n  - name: r\n    phase: nope\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'phase' under 'requests' is not one of [SETUP, MAIN, TEARDOWN]");
    }

    @Test
    void load_namesAKeyAtTheTopOfTheDocumentAlone() {
        // given
        var yaml = "name: [a, b]\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'name' is not a String")
                .hasMessageNotContaining("under");
    }

    @Test
    void load_callsAFieldHoldingSeveralValuesAListOrAMapping() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\ntags: smoke\n"))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'tags' is not a list");
        assertThatThrownBy(() -> underTest.load("name: s\nsetVars: [a]\n"))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'setVars' is not a mapping");
    }

    @Test
    void load_namesAListEntryOfTheWrongShapeWithoutItsPosition() {
        // given - a request written as a plain string
        var yaml = "name: s\nrequests:\n  - plain\n";

        // then - the line and column place it, so the index is not printed
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("An entry under 'requests' is not a Request")
                .hasMessageNotContaining("'0'");
    }

    @Test
    void load_unescapesAKeyWhenNamingIt() {
        // given - a header name holding '/', which the pointer escapes
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        a/b:
                          x: y
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'a/b' under 'headers' is not a String");
    }

    @Test
    void load_namesAKeyMadeOfDigitsAsAKey() {
        // given - a header named '200' holding a mapping; a key, not a list position
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        200:
                          x: y
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'200' under 'headers' is not a String");
    }

    @Test
    void load_withholdsTheMessageOfAConstructorThatRejectsAValueWithAnotherException() {
        // given - a plugin's definition whose constructor quotes the value in a non-BRAT exception
        var loader =
                new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class, "picky", PickyDefinition.class), Set.of());
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      protocol: picky
                      target: s3cr3t-token-value
                """;

        // then
        assertThatThrownBy(() -> loader.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("'requestDefinition' under 'requests' is not a PickyDefinition")
                .hasMessageNotContaining("s3cr3t-token-value");
    }

    /** A plugin's definition that rejects every value with an exception that is not a BratException. */
    public static final class PickyDefinition extends ConfigData implements RequestDefinition {

        @JsonCreator
        public PickyDefinition(String target) {
            super(null);
            throw new IllegalArgumentException("will not take " + target);
        }

        @Override
        public String protocol() {
            return "picky";
        }
    }

    // ---------- defaults ----------

    private static HttpRequestDefinition definitionOf(Suite suite, int request) {
        return (HttpRequestDefinition) suite.requests().get(request).requestDefinition();
    }

    @Test
    void load_givesEveryRequestTheDefaultsOfItsProtocolWhateverItsPhase() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - name: log in
                    phase: setup
                    requestDefinition:
                      url: http://x/login
                  - name: read
                    requestDefinition:
                      url: http://x/read
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(definitionOf(suite, 0).getHeaders()).containsEntry("Accept", "application/json");
        assertThat(definitionOf(suite, 1).getHeaders()).containsEntry("Accept", "application/json");
    }

    @Test
    void load_letsARequestsOwnValueWinOverADefault() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    method: POST
                    headers:
                      Accept: application/json
                      X-Tenant: acme
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        X-Tenant: other
                """;

        // when
        var definition = definitionOf(underTest.load(yaml), 0);

        // then
        assertThat(definition.getMethod()).isEqualTo("POST");
        assertThat(definition.getHeaders())
                .containsExactly(Map.entry("Accept", "application/json"), Map.entry("X-Tenant", "other"));
    }

    @Test
    void load_mergesASubSuitesDefaultsOverItsParentsAndOnlyForItsOwnRequests() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                      X-Tenant: acme
                requests:
                  - name: outer
                    requestDefinition:
                      url: http://x
                subSuites:
                  - name: inner
                    defaults:
                      http:
                        headers:
                          X-Tenant: other
                          X-Trace: on
                    requests:
                      - name: r
                        requestDefinition:
                          url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(definitionOf(suite, 0).getHeaders())
                .containsExactly(Map.entry("Accept", "application/json"), Map.entry("X-Tenant", "acme"));
        assertThat(definitionOf(suite.subSuites().getFirst(), 0).getHeaders())
                .containsExactly(
                        Map.entry("Accept", "application/json"),
                        Map.entry("X-Tenant", "other"),
                        Map.entry("X-Trace", "on"));
    }

    @Test
    void load_letsARequestRemoveAnInheritedDefault() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                      X-Tenant: acme
                requests:
                  - name: a missing tenant is refused
                    requestDefinition:
                      url: http://x
                      headers:
                        X-Tenant: !remove
                """;

        // when
        var definition = definitionOf(underTest.load(yaml), 0);

        // then
        assertThat(definition.getHeaders()).containsExactly(Map.entry("Accept", "application/json"));
    }

    @Test
    void load_letsASubSuiteRemoveAParentsDefault() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                      X-Tenant: acme
                subSuites:
                  - name: inner
                    defaults:
                      http:
                        headers:
                          X-Tenant: !remove
                    requests:
                      - name: r
                        requestDefinition:
                          url: http://x
                """;

        // when
        var definition = definitionOf(underTest.load(yaml).subSuites().getFirst(), 0);

        // then
        assertThat(definition.getHeaders()).containsExactly(Map.entry("Accept", "application/json"));
    }

    @Test
    void load_givesASubSuiteWithoutDefaultsOfItsOwnItsParents() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                subSuites:
                  - name: middle
                    subSuites:
                      - name: inner
                        requests:
                          - name: r
                            requestDefinition:
                              url: http://x
                """;

        // when
        var inner = underTest.load(yaml).subSuites().getFirst().subSuites().getFirst();

        // then
        assertThat(definitionOf(inner, 0).getHeaders()).containsEntry("Accept", "application/json");
    }

    @Test
    void load_appliesDefaultsDeclaredOnlyInASubSuite() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: outer
                    requestDefinition:
                      url: http://x
                subSuites:
                  - name: inner
                    defaults:
                      http:
                        method: POST
                    requests:
                      - name: r
                        requestDefinition:
                          url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(definitionOf(suite, 0).getMethod()).isEqualTo("GET");
        assertThat(definitionOf(suite.subSuites().getFirst(), 0).getMethod()).isEqualTo("POST");
    }

    @Test
    void load_leavesARequestWhoseProtocolHasNoDefaultsAsItIs() {
        // given
        var loader = new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class, "stub", StubDefinition.class), Set.of());
        var yaml = """
                name: s
                defaults:
                  http:
                    url: http://x
                requests:
                  - name: plugin
                    requestDefinition:
                      protocol: stub
                      target: somewhere
                """;

        // when
        var definition =
                (StubDefinition) loader.load(yaml).requests().getFirst().requestDefinition();

        // then
        assertThat(definition.getTarget()).isEqualTo("somewhere");
    }

    @Test
    void load_rejectsARemoveInDefaultsThatFindsNothingInTheParents() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                subSuites:
                  - name: inner
                    defaults:
                      http:
                        headers:
                          X-Tenant: !remove
                """;

        // when / then - reported even though no request is there to inherit it
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!remove' found nothing to remove")
                .hasMessageContaining("inherit from a parent suite's 'defaults'")
                .hasMessageNotContaining("request")
                .hasMessageContaining("line 11, column 11");
    }

    @Test
    void load_leavesAWronglyShapedListForBindingToReport() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    method: POST
                requests: not a list
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'requests'")
                .hasMessageContaining("line 5");
    }

    @Test
    void load_leavesAWronglyShapedRequestOrSuiteForBindingToReport() {
        // given - the second sub-suite's defaults make the walk meet the first, which is text
        var badRequest = """
                name: s
                defaults:
                  http:
                    method: POST
                requests:
                  - just text
                """;
        var badSuite = """
                name: s
                subSuites:
                  - just text
                  - name: inner
                    defaults:
                      http:
                        method: POST
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(badRequest))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("An entry under 'requests'");
        assertThatThrownBy(() -> underTest.load(badSuite))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("An entry under 'subSuites'");
    }

    @Test
    void load_givesARequestWithNoDefinitionTheDefaultsAlone() {
        // given
        var yaml = """
                name: s
                defaults:
                  http:
                    url: http://x/health
                requests:
                  - name: health
                """;

        // when
        var definition = definitionOf(underTest.load(yaml), 0);

        // then
        assertThat(definition.getUrl()).isEqualTo("http://x/health");
    }

    @Test
    void load_givesARequestOfAnotherProtocolNoneOfTheHttpDefaults() {
        // given
        var loader = new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class, "stub", StubDefinition.class), Set.of());
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                  stub:
                    target: from-defaults
                requests:
                  - name: plugin
                    requestDefinition:
                      protocol: stub
                  - name: http
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = loader.load(yaml);

        // then - each protocol gets its own block, and only that
        assertThat(((StubDefinition) suite.requests().getFirst().requestDefinition()).getTarget())
                .isEqualTo("from-defaults");
        assertThat(definitionOf(suite, 1).getHeaders()).containsEntry("Accept", "application/json");
    }

    @Test
    void load_mergesARequestDefinitionKeyByKeyEvenWhereAnObjectHoldsAType() {
        // given - inside a request definition nothing is replaced whole: a body field named type is data
        var yaml = """
                name: s
                defaults:
                  http:
                    body:
                      json:
                        type: basic
                        username: alice
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      body:
                        json:
                          type: premium
                """;

        // when
        var definition = definitionOf(underTest.load(yaml), 0);

        // then
        assertThat(definition.getBody().getPayload()).isEqualTo("{\"type\":\"premium\",\"username\":\"alice\"}");
    }

    @Test
    void load_rejectsADefaultsKeyThatIsNoProtocolNamingTheKnownOnes() {
        // given
        var yaml = """
                name: s
                defaults:
                  htpp:
                    method: POST
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("htpp")
                .hasMessageContaining("http")
                .hasMessageContaining("line 3");
    }

    @Test
    void load_rejectsDefaultsThatAreNotAMapping() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\ndefaults: [http]\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("defaults")
                .hasMessageContaining("line 2");
        assertThatThrownBy(() -> underTest.load("name: s\ndefaults:\n  http: text\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("http")
                .hasMessageContaining("line 3");
    }

    @Test
    void load_placesAnInheritedValueWhereItWasWrittenAndNamesTheRequest() {
        // given - a header value of the wrong shape, written in the defaults
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept:
                        nested: map
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'Accept' under 'headers'")
                .hasMessageContaining("at line 5, column 7, inherited by the request at line 8, column 5");
    }

    @Test
    void load_saysABindingErrorIncludesAnInheritedValue() {
        // given - Accept inherited, accept written: the clash is reported at the definition
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: text/plain
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        accept: application/json
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("differ only in case")
                .hasMessageContaining("(it includes a value written at line 5, column 7, "
                        + "inherited by the request at line 7, column 5)");
    }

    // ---------- !remove ----------

    @Test
    void load_rejectsARemoveThatFindsNothingToRemove() {
        // given - no default holds X-Tenant
        var yaml = """
                name: s
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        X-Tenant: !remove
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!remove' found nothing to remove")
                .hasMessageContaining("line 11");
    }

    @Test
    void load_rejectsARemoveWhereNoMergeReachesIt() {
        // when / then - a suite's own key is never merged into
        assertThatThrownBy(() -> underTest.load("name: s\ndescription: !remove\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!remove' found nothing to remove")
                .hasMessageContaining("line 2");
    }

    @Test
    void load_rejectsARemoveWrittenWithAValue() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\ndescription: !remove text\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("!remove")
                .hasMessageContaining("no value")
                .hasMessageContaining("line 2");
    }

    // ---------- the body ----------

    private static String requestWithBody(String body) {
        return """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      method: POST
                      body:
                """ + body.indent(8);
    }

    @Test
    void load_bindsAFormInTheOrderWritten() {
        // given
        var yaml = requestWithBody("""
                form:
                  grant_type: client_credentials
                  client_id: 123
                  client_secret: "${secrets.clientSecret}"
                """);

        // when
        var suite = underTest.load(yaml);

        // then - a YAML number binds as text
        var body = ((HttpRequestDefinition) suite.requests().getFirst().requestDefinition()).getBody();
        assertThat(body.getForm())
                .containsExactly(
                        Map.entry("grant_type", "client_credentials"),
                        Map.entry("client_id", "123"),
                        Map.entry("client_secret", "${secrets.clientSecret}"));
    }

    @Test
    void load_bindsARawAndAFileBody() {
        // when
        var raw = underTest.load(requestWithBody("raw: '{\"a\": 1}'\n"));
        var file = underTest.load(requestWithBody("file: bodies/order.json\n"));

        // then
        assertThat(((HttpRequestDefinition) raw.requests().getFirst().requestDefinition())
                        .getBody()
                        .getRaw())
                .isEqualTo("{\"a\": 1}");
        assertThat(((HttpRequestDefinition) file.requests().getFirst().requestDefinition())
                        .getBody()
                        .getFile())
                .isEqualTo("bodies/order.json");
    }

    @Test
    void load_rejectsAnUnknownBodyKeyWithItsPosition() {
        // when / then - beside a valid kind, the unknown key is named
        assertThatThrownBy(() -> underTest.load(requestWithBody("raw: x\nfomr:\n  a: 1\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("fomr")
                .hasMessageContaining("line");
    }

    @Test
    void load_pointsAtTheSpellingWhenABodyHoldsOnlyUnknownKeys() {
        // when / then - the body is checked before the unknown key is reported, so it says what to look
        // for, and where. The key core used to derive is one of these: a suite can no longer write it
        assertThatThrownBy(() -> underTest.load(requestWithBody("fomr:\n  a: 1\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("spelling")
                .hasMessageContaining("line 7");
        assertThatThrownBy(() -> underTest.load(requestWithBody("_bodyString: a=1\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("spelling");
    }

    @Test
    void load_rejectsABodyDeclaringTwoKinds() {
        // when / then
        assertThatThrownBy(() -> underTest.load(requestWithBody("raw: x\nform:\n  a: 1\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("raw and form")
                .hasMessageContaining("line");
    }

    @Test
    void load_rejectsAnEmptyBody() {
        // when / then
        assertThatThrownBy(() -> underTest.load(requestWithBody("{}\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("none of raw, file, form or json");
    }

    @Test
    void load_bindsAJsonBodyAsComposedKeepingItsOrderAndTypes() {
        // given
        var yaml = requestWithBody("""
                json:
                  username: alice
                  age: 30
                  price: 9.90
                  zip: "01234"
                  active: true
                  manager: null
                  roles: [admin, dev]
                  id: "${vars.aliceId}"
                """);

        // when
        var suite = underTest.load(yaml);

        // then - a number keeps the digits written, and a quoted one stays text
        var body = ((HttpRequestDefinition) suite.requests().getFirst().requestDefinition()).getBody();
        assertThat(body.getPayload())
                .isEqualTo("{\"username\":\"alice\",\"age\":30,\"price\":9.90,\"zip\":\"01234\","
                        + "\"active\":true,\"manager\":null,\"roles\":[\"admin\",\"dev\"],"
                        + "\"id\":\"${vars.aliceId}\"}");
    }

    @Test
    void load_bindsAJsonBodyThatIsAListOrAScalar() {
        // when
        var list = underTest.load(requestWithBody("json: [1, 2]\n"));
        var scalar = underTest.load(requestWithBody("json: \"${vars.order}\"\n"));

        // then
        assertThat(((HttpRequestDefinition) list.requests().getFirst().requestDefinition())
                        .getBody()
                        .getPayload())
                .isEqualTo("[1,2]");
        assertThat(((HttpRequestDefinition) scalar.requests().getFirst().requestDefinition())
                        .getBody()
                        .getJson())
                .isEqualTo("${vars.order}");
    }

    @Test
    void load_rejectsAJsonBodyWithNoValueSayingHowToSendNull() {
        // when / then - both spellings of "no value" are refused, with the way to send a bare null
        for (var json : new String[] {"json:\n", "json: ~\n", "json: null\n"}) {
            assertThatThrownBy(() -> underTest.load(requestWithBody(json)))
                    .as(json)
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining("json")
                    .hasMessageContaining("raw: \"null\"")
                    .hasMessageContaining("line");
        }
    }

    @Test
    void load_rejectsAJsonBodyBesideAnotherKind() {
        // when / then
        assertThatThrownBy(() -> underTest.load(requestWithBody("raw: x\njson:\n  a: 1\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("raw and json")
                .hasMessageContaining("line");
    }

    @Test
    void load_rejectsAFormEntryWithNoValueNamingIt() {
        // when / then - `client_id:` with nothing after it
        assertThatThrownBy(() -> underTest.load(requestWithBody("form:\n  client_id:\n")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("client_id");
    }

    @Test
    void load_bindsAnEmptyFormValueAsEmptyText() {
        // when
        var suite = underTest.load(requestWithBody("form:\n  client_id: \"\"\n"));

        // then
        var body = ((HttpRequestDefinition) suite.requests().getFirst().requestDefinition()).getBody();
        assertThat(body.getForm()).containsEntry("client_id", "");
    }

    @Test
    void load_rejectsAFormUnderAnotherContentType() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      headers:
                        Content-Type: application/json
                      body:
                        form:
                          a: 1
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("application/json");
    }

    @Test
    void load_rejectsAnEmptyDocument() {
        assertThatThrownBy(() -> underTest.load("")).isInstanceOf(BratException.class);
    }

    @Test
    void load_rejectsADocumentThatIsNotAMapping() {
        assertThatThrownBy(() -> underTest.load("- one\n- two\n")).isInstanceOf(BratException.class);
    }

    @Test
    void load_rejectsMalformedYaml() {
        assertThatThrownBy(() -> underTest.load("name: [unclosed\n")).isInstanceOf(BratException.class);
    }

    // ---------- addressability ----------

    @Test
    void load_rejectsASuiteWithoutAName() {
        assertThatThrownBy(() -> underTest.load("constants:\n  x: 1\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("name");
    }

    @Test
    void load_rejectsARequestWithoutAName() {
        // given
        var yaml = "name: s\nrequests:\n  - id: r1\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("name");
    }

    // --- tags ---

    @Test
    void load_bindsTagsOnASuiteAndARequestAsWritten() {
        // given
        var yaml = """
                name: s
                tags: [owner:orders-team]
                requests:
                  - name: r
                    tags: [smoke, v1.2_x]
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.tags()).containsExactly("owner:orders-team");
        assertThat(suite.requests().getFirst().tags()).containsExactly("smoke", "v1.2_x");
    }

    @Test
    void load_bindsNoTagsWhereNoneAreWritten() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.tags()).isEmpty();
        assertThat(suite.requests().getFirst().tags()).isEmpty();
    }

    @Test
    void load_rejectsATagOutsideTheAlphabetQuotingItWhereItWasWritten() {
        // given - upper case: a second spelling of one tag would let --exclude-tag miss it
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                    tags:
                      - smoke
                      - Slow
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'Slow'", "lower-case", "line 8, column 9");
    }

    @Test
    void load_rejectsATagNotStartingWithALetterOrADigit() {
        // given
        var yaml = """
                name: s
                tags: [.smoke]
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'.smoke'");
    }

    @Test
    void load_rejectsATagHoldingATokenSayingTagsAreNotInterpolated() {
        // given
        var yaml = """
                name: s
                tags: ["${env.tier}"]
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("not interpolated");
    }

    @Test
    void load_rejectsATagWithNoValue() {
        // given
        var yaml = """
                name: s
                tags: [smoke, null]
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("needs a value");
    }

    @Test
    void load_rejectsATagListedTwiceAtTheSecond() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                    tags:
                      - smoke
                      - smoke
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'smoke'", "twice", "line 8, column 9");
    }

    @Test
    void load_acceptsATagASuiteAndARequestBeneathItBothGive() {
        // given - only one node's own list is compared
        var yaml = """
                name: s
                tags: [smoke]
                requests:
                  - name: r
                    tags: [smoke]
                    requestDefinition:
                      url: http://x
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests().getFirst().tags()).containsExactly("smoke");
    }

    @ParameterizedTest
    @ValueSource(strings = {"setup", "teardown"})
    void load_rejectsTagsOnASetupOrTeardownRequest(String phase) {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    phase: %s
                    tags: [smoke]
                    requestDefinition:
                      url: http://x
                """.formatted(phase);

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("setup or teardown", "line 5, column 5");
    }

    @Test
    void load_reportsTagsOnASetupRequestBeforeWhatIsWrongWithTheTagsThemselves() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    phase: setup
                    tags: [Smoke]
                    requestDefinition:
                      url: http://x
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("setup or teardown")
                .hasMessageNotContaining("'Smoke'");
    }

    @Test
    void load_addsACasesTagsToTheRequestsRatherThanReplacingThem() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    tags: [smoke, orders]
                    requestDefinition:
                      url: http://x
                    cases:
                      - name: a
                        tags: [prod-only, smoke]
                      - name: b
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests())
                .extracting(Request::tags)
                .containsExactly(List.of("smoke", "orders", "prod-only"), List.of("smoke", "orders"));
    }

    @Test
    void load_addsACallsTagsToTheTemplatesRatherThanReplacingThem() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    tags: [smoke]
                """;
        var template = """
                requests:
                  - name: create user
                    tags: [destructive]
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests().getFirst().tags()).containsExactly("destructive", "smoke");
    }

    @Test
    void load_addsASubSuiteCasesTagsToTheSubSuitesRatherThanReplacingThem() {
        // given
        var yaml = """
                name: s
                subSuites:
                  - name: orders
                    tags: [orders]
                    requests:
                      - name: r
                        requestDefinition:
                          url: http://x
                    cases:
                      - name: eu
                        tags: [eu]
                      - name: us
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.subSuites())
                .extracting(Suite::tags)
                .containsExactly(List.of("orders", "eu"), List.of("orders"));
    }

    @Test
    void load_addsASubSuiteCallsTagsToTheTemplatesRatherThanReplacingThem() {
        // given
        var yaml = """
                name: users
                subSuites:
                  - template: user-crud
                    tags: [smoke]
                """;
        var template = """
                subSuites:
                  - name: user crud
                    tags: [users]
                    requests:
                      - name: r
                        requestDefinition:
                          url: http://x
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("user-crud", template));

        // then
        assertThat(suite.subSuites().getFirst().tags()).containsExactly("users", "smoke");
    }

    @Test
    void load_acceptsACallsQuotedTagTheTemplateGivesUnquoted() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    tags: ["2024"]
                """;
        var template = """
                requests:
                  - name: create user
                    tags: [2024]
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests().getFirst().tags()).containsExactly("2024");
    }

    @Test
    void load_removesATemplatesTagsWithRemoveAtTheCall() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    tags: !remove
                """;
        var template = """
                requests:
                  - name: create user
                    tags: [destructive]
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests().getFirst().tags()).isEmpty();
    }

    @Test
    void load_checksATagBuiltFromATemplateArgAsTheValueItBecame() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      tier: Gold
                """;
        var template = """
                args:
                  tier:
                requests:
                  - name: create user
                    tags: ["{{tier}}"]
                    requestDefinition:
                      url: http://x/users
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'Gold'");
    }

    @Test
    void load_acceptsATagBuiltFromATemplateArg() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      tier: gold
                """;
        var template = """
                args:
                  tier:
                requests:
                  - name: create user
                    tags: ["{{tier}}"]
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests().getFirst().tags()).containsExactly("gold");
    }

    @Test
    void load_reportsABadTagACaseAddsWhereTheCaseWroteIt() {
        // given - the tag sits at index 1 of the merged list and was written at index 0 of the case's
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                    tags:
                      - smoke
                    cases:
                      - name: a
                        tags:
                          - Slow
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'Slow'", "line 11, column 13");
    }

    @Test
    void load_acceptsATagACaseRepeatsFromItsRequest() {
        // given - the union holds it once; it is no duplicate the author wrote in one list
        var yaml = """
                name: s
                requests:
                  - name: r
                    tags: [smoke]
                    requestDefinition:
                      url: http://x
                    cases:
                      - name: a
                        tags: [smoke]
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests().getFirst().tags()).containsExactly("smoke");
    }

    @Test
    void load_rejectsASlashInAName() {
        // given - the path separator; a name holding one would make an address ambiguous
        var yaml = "name: happy/path\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("/");
    }

    @Test
    void load_rejectsTwoSiblingsSharingAName() {
        // given - two nodes would share one address
        var yaml = """
                name: s
                requests:
                  - name: create
                  - name: create
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("create");
    }

    @Test
    void load_rejectsARequestAndASubSuiteSharingAName() {
        // given - both contribute a path segment, so both would address as s/login
        var yaml = """
                name: s
                requests:
                  - name: login
                subSuites:
                  - name: login
                """;

        // then - the sibling namespace is shared across the two kinds, not one per list
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("login");
    }

    @Test
    void load_rejectsTwoSubSuitesSharingAName() {
        // given
        var yaml = """
                name: s
                subSuites:
                  - name: a
                  - name: a
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("a");
    }

    @Test
    void load_allowsTheSameNameUnderDifferentParents() {
        // given - siblings must differ; cousins need not, since the path disambiguates them
        var yaml = """
                name: s
                subSuites:
                  - name: a
                    requests:
                      - name: create
                  - name: b
                    requests:
                      - name: create
                """;

        // then
        assertThatCode(() -> underTest.load(yaml)).doesNotThrowAnyException();
    }

    @Test
    void load_rejectsTwoRequestsSharingAnId() {
        // given - a duplicate id is undetectable at any later point of use
        var yaml = """
                name: s
                subSuites:
                  - name: a
                    requests:
                      - name: one
                        id: shared
                  - name: b
                    requests:
                      - name: two
                        id: shared
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("shared");
    }

    @Test
    void load_rejectsConstantsOnASubSuite() {
        // given - the namespace is flat, so a nested constant would leak to every later sibling
        var yaml = """
                name: s
                subSuites:
                  - name: a
                    constants:
                      x: 1
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("constants");
    }

    @Test
    void load_allowsConstantsOnTheRootSuite() {
        // then
        assertThatCode(() -> underTest.load("name: s\nconstants:\n  x: 1\n")).doesNotThrowAnyException();
    }

    // ---------- required nested values ----------

    @Test
    void load_rejectsARepeatUntilWithoutACondition() {
        // given - "repeat until" with nothing to wait for is not "repeat N times"
        var yaml = """
                name: s
                requests:
                  - name: r
                    flowControl:
                      repeatUntil:
                        maxAttempts: 10
                """;

        // then - the interpolator rejects this too, but only the loader can say which line
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("condition")
                .hasMessageContaining("line");
    }

    @Test
    void load_allowsAFlowControlWithoutARepeatUntil() {
        // given - pacing a request is not repeating it, so there is nothing to require
        var yaml = """
                name: s
                requests:
                  - name: r
                    flowControl:
                      waitAfter: "500"
                """;

        // then
        assertThatCode(() -> underTest.load(yaml)).doesNotThrowAnyException();
    }

    // ---------- auth types ----------

    @Test
    void load_acceptsARegisteredAuthType() {
        // given
        var yaml = """
                name: s
                auth:
                  type: basic
                  args:
                    username: admin
                    password: "${secrets.adminPassword}"
                requests:
                  - name: r
                """;

        // then
        assertThatCode(() -> underTest.load(yaml)).doesNotThrowAnyException();
    }

    @Test
    void load_rejectsAnUnknownAuthTypeOnARequestNamingItsPositionAndTheRegisteredTypes() {
        // given - a typo is known before the run, so it fails before any request is sent
        var yaml = """
                name: s
                requests:
                  - name: r
                    auth:
                      type: bearr
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("bearr")
                .hasMessageContaining("line 5")
                .hasMessageContaining("apikey, basic, bearer, none");
    }

    @Test
    void load_rejectsAnUnknownAuthTypeOnANestedSuite() {
        // given
        var yaml = """
                name: s
                subSuites:
                  - name: admin
                    auth:
                      type: oauth2
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("oauth2")
                .hasMessageContaining("line 5");
    }

    @Test
    void load_listsTheTypesThisLoaderWasGivenSorted() {
        // given
        var loader = new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class), Set.of("zeta", "none", "alpha"));
        var yaml = "name: s\nauth:\n  type: beta\n";

        // then
        assertThatThrownBy(() -> loader.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("alpha, none, zeta");
    }

    @Test
    void load_acceptsAPluginsAuthTypeThisLoaderWasGiven() {
        // given
        var loader = new SuiteLoader(Map.of(HTTP, HttpRequestDefinition.class), Set.of("aws-sigv4"));
        var yaml = "name: s\nauth:\n  type: aws-sigv4\n";

        // then
        assertThatCode(() -> loader.load(yaml)).doesNotThrowAnyException();
    }

    @Test
    void load_matchesAnAuthTypeExactly() {
        // given - execution looks the type up exactly, so the loader must not accept what it would not find
        var yaml = "name: s\nauth:\n  type: Bearer\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("Bearer");
    }

    @Test
    void load_leavesATokenisedAuthTypeToExecution() {
        // given - its value is not known until the run
        var yaml = """
                name: s
                requests:
                  - name: whole
                    auth:
                      type: "${vars.authType}"
                  - name: partial
                    auth:
                      type: "aws-${vars.signatureVersion}"
                """;

        // then
        assertThatCode(() -> underTest.load(yaml)).doesNotThrowAnyException();
    }

    @Test
    void load_rejectsAnAuthWithoutATypeAtTheBlock() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: r
                    auth:
                      args:
                        token: abc
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("type")
                .hasMessageContaining("line 4")
                .hasMessageNotContaining("abc");
    }

    @Test
    void load_rejectsABlankAuthType() {
        // given
        var yaml = """
                name: s
                auth:
                  type: " "
                """;

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("type")
                .hasMessageContaining("line 2");
    }

    @Test
    void load_leavesANodeWithoutAuthAlone() {
        // given - no auth inherits, which is not an auth without a type
        var yaml = "name: s\nauth:\nrequests:\n  - name: r\n";

        // then
        assertThatCode(() -> underTest.load(yaml)).doesNotThrowAnyException();
    }

    @Test
    void httpOnly_knowsCoresAuthTypes() {
        // given
        var yaml = """
                name: s
                requests:
                  - name: none
                    auth:
                      type: none
                  - name: basic
                    auth:
                      type: basic
                  - name: bearer
                    auth:
                      type: bearer
                  - name: apikey
                    auth:
                      type: apikey
                """;

        // then - args are the handler's to check, at execution
        assertThatCode(() -> SuiteLoader.httpOnly().load(yaml)).doesNotThrowAnyException();
    }

    // ---------- what an error may say ----------

    @Test
    void load_neverEchoesAValue() {
        // given - a suite file may hold a literal credential, and an error travels into CI logs
        var secret = "s3cr3t-token-value";
        var yaml = "name: s\nunknownKey: " + secret + "\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("unknownKey")
                .hasMessageNotContaining(secret);
    }

    @Test
    void load_namesTheOriginWhenGivenOne() {
        // given
        var yaml = "name: s\nunknownKey: x\n";

        // then
        assertThatThrownBy(() -> underTest.load(yaml, "order-api.yaml"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("order-api.yaml");
    }

    // ---------- followRedirects ----------

    @Test
    void load_bindsFollowRedirectsOnASuiteAndARequestQuotedOrNot() {
        // given
        var yaml = """
                name: s
                followRedirects: true
                requests:
                  - name: r
                    followRedirects: "${params.follow:-false}"
                """;

        // when
        var suite = underTest.load(yaml);

        // then - an unquoted YAML boolean binds as its text
        assertThat(suite.followRedirects()).isEqualTo("true");
        assertThat(suite.requests().getFirst().followRedirects()).isEqualTo("${params.follow:-false}");
    }

    @Test
    void load_rejectsFollowRedirectsInsideTheRequestDefinition() {
        // given - it says what the run does, not what is sent
        var yaml = """
                name: s
                requests:
                  - name: r
                    requestDefinition:
                      url: http://x
                      followRedirects: true
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("followRedirects");
    }

    // ---------- templates ----------

    private static final String TEMPLATE_ORIGIN = "file:/work/api/templates/temp-user.brat-template.yaml";

    @Test
    void load_bindsTheRequestsATemplateGives() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests()).singleElement().satisfies(request -> {
            assertThat(request.name()).isEqualTo("create user");
            assertThat(((HttpRequestDefinition) request.requestDefinition()).getUrl())
                    .isEqualTo("http://x/users");
        });
    }

    @Test
    void load_givesTheRequestsATemplateGivesTheirSuitesDefaults() {
        // given
        var yaml = """
                name: users
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - template: temp-user
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        var definition = (HttpRequestDefinition) suite.requests().getFirst().requestDefinition();
        assertThat(definition.getHeaders()).containsEntry("Accept", "application/json");
    }

    @Test
    void load_namesTheTemplatesFileForAnErrorInAValueItGivesThenWhereItWasUsed() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefnition:
                      url: http://x/users
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessage(TEMPLATE_ORIGIN + ": Unknown key 'requestDefnition' at line 3, column 5, "
                        + "used at file:/work/api/users.brat.yaml line 3, column 5");
    }

    @Test
    void load_bindsTheRequestsATemplateGivesWithTheCallsArgsSubstituted() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: alice
                      age: 30
                """;
        var template = """
                args:
                  user:
                  age:
                requests:
                  - name: create {{user}}
                    requestDefinition:
                      url: http://x/users
                      method: POST
                      body:
                        json:
                          username: "{{user}}"
                          age: "{{age}}"
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        var request = suite.requests().getFirst();
        assertThat(request.name()).isEqualTo("create alice");
        assertThat(((HttpRequestDefinition) request.requestDefinition())
                        .getBody()
                        .getJson())
                .isEqualTo(Map.of("username", "alice", "age", new BigDecimal("30")));
    }

    @Test
    void load_placesAnErrorInAWholeValueArgWhereTheCallerWroteIt() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      phase: setp
                """;
        var template = """
                args:
                  phase:
                requests:
                  - name: create user
                    phase: "{{phase}}"
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/users.brat.yaml: ")
                .hasMessageContaining("'phase'")
                .hasMessageContaining("at line 5, column 7");
    }

    @Test
    void load_rejectsAnUnquotedPlaceholderInTheSuiteSayingItIsNotATemplate() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read
                    phase: {{phase}}
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "users.brat.yaml"))
                .isInstanceOf(BratException.class)
                .hasMessage("users.brat.yaml: '{{phase}}' is a template placeholder, and this file is not a template"
                        + " at line 4, column 5");
    }

    @Test
    void load_rejectsAnUnquotedPlaceholderTheCallPassesAsAnArgAtTheArg() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: {{name}}
                """;
        var template = """
                args:
                  user:
                requests:
                  - name: "{{user}}"
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'{{name}}'")
                .hasMessageContaining("not a template")
                .hasMessageEndingWith("at line 5, column 7");
    }

    @Test
    void load_sendsAQuotedPlaceholderInTheSuiteAsWritten() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read {{user}}
                """;

        // when
        var suite = underTest.load(yaml, "users.brat.yaml");

        // then
        assertThat(suite.requests().getFirst().name()).isEqualTo("read {{user}}");
    }

    @Test
    void load_withoutATemplateSourceRejectsATemplateCall() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "users.brat.yaml"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'temp-user'")
                .hasMessageContaining("without a template source")
                .hasMessageEndingWith("at line 3, column 5");
    }

    @Test
    void load_bindsACallSiteKeyOverTheTemplatesRequest() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    name: create bob
                    requestDefinition:
                      method: PUT
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                      method: POST
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(suite.requests()).singleElement().satisfies(request -> {
            assertThat(request.name()).isEqualTo("create bob");
            var definition = (HttpRequestDefinition) request.requestDefinition();
            assertThat(definition.getUrl()).isEqualTo("http://x/users");
            assertThat(definition.getMethod()).isEqualTo("PUT");
        });
    }

    @Test
    void load_letsACallSiteRemoveADefaultTheTemplatesRequestWouldInherit() {
        // given - the template has no X-Tenant, so the marker waits for the defaults
        var yaml = """
                name: users
                defaults:
                  http:
                    headers:
                      X-Tenant: acme
                      Accept: application/json
                requests:
                  - template: temp-user
                    requestDefinition:
                      headers:
                        X-Tenant: !remove
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(definitionOf(suite, 0).getHeaders()).isEqualTo(Map.of("Accept", "application/json"));
    }

    @Test
    void load_rejectsACallSiteRemoveThatNothingConsumesSayingWhatItDeletes() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    requestDefinition:
                      headers:
                        X-Tenant: !remove
                """;
        var template = """
                requests:
                  - name: create user
                    requestDefinition:
                      url: http://x/users
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessage("file:/work/api/users.brat.yaml: '!remove' found nothing to remove. It deletes a key"
                        + " that would otherwise be inherited from a template or from defaults at line 6, column 9");
    }

    @Test
    void load_bindsTheAssertionsAnAssertionsTemplateGivesOverriddenAtTheCallSite() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x/users/1
                    responseActions:
                      assertions:
                        - template: problem-json
                          severity: WARN
                """;
        var template = """
                assertions:
                  - a: "${response.statusCode}"
                    func: isEqualTo
                    b: 404
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("problem-json", template));

        // then
        assertThat(suite.requests().getFirst().responseActions().getAssertions())
                .singleElement()
                .satisfies(assertion -> {
                    assertThat(assertion.getFunc()).isEqualTo("isEqualTo");
                    assertThat(assertion.getSeverity()).isEqualTo(AssertionSeverity.WARN);
                });
    }

    @Test
    void load_bindsTheRequestsOfNestedTemplates() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: outer
                    args:
                      user: bob
                """;
        var outer = """
                args:
                  user:
                requests:
                  - template: inner
                    args:
                      who: "{{user}}"
                """;
        var inner = """
                args:
                  who:
                requests:
                  - name: "create {{who}}"
                    requestDefinition:
                      url: "http://x/users/{{who}}"
                """;
        TemplateSource source = name -> Optional.ofNullable(
                        Map.of("outer", outer, "inner", inner).get(name))
                .map(content ->
                        new SourceDocument(content, "file:/work/api/templates/" + name + ".brat-template.yaml"));

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", source);

        // then
        assertThat(suite.requests()).singleElement().satisfies(request -> {
            assertThat(request.name()).isEqualTo("create bob");
            assertThat(((HttpRequestDefinition) request.requestDefinition()).getUrl())
                    .isEqualTo("http://x/users/bob");
        });
    }

    @Test
    void load_namesWhereTheFirstOfTwoSiblingsSharingANameIsAndGivesNoHintForTwoWrittenApart() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\nrequests:\n  - name: a\n  - name: a\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("Two siblings are named 'a'", "line 3, column 5")
                .hasMessageNotContaining("arg")
                .hasMessageEndingWith("at line 4, column 5");
    }

    @Test
    void load_namesWhereTheFirstOfTwoRequestsSharingAnIdIs() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\nrequests:\n  - name: a\n    id: x\n  - name: b\n    id: x\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("the id 'x'", "line 4, column 5")
                .hasMessageNotContaining("case")
                .hasMessageEndingWith("at line 6, column 5");
    }

    @Test
    void load_hintsAtAnArgOrANameBesideTheCallForANameATemplateGivesAtEachUse() {
        // given
        var yaml = "name: users\nrequests:\n  - template: temp-user\n  - template: temp-user\n";
        var template = "requests:\n  - name: create user\n";

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("Two siblings are named 'create user'", "arg", "'name:' beside 'template:'");
    }

    @Test
    void load_hintsAtAnArgForAnIdATemplateGivesAtEachUse() {
        // given
        var yaml = """
                name: users
                requests:
                  - template: temp-user
                    args:
                      user: alice
                  - template: temp-user
                    args:
                      user: bob
                """;
        var template = "args:\n  user:\nrequests:\n  - name: \"create {{user}}\"\n    id: create-user\n";

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("the id 'create-user'", "arg")
                .hasMessageNotContaining("'name:'");
    }

    @Test
    void load_hintsAtAnIdOnEachCaseForAnIdCopiedIntoEveryCase() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read
                    id: read-user
                    cases:
                      - name: a
                      - name: b
                """;

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("the id 'read-user'", "'id:' on each case");
    }

    @Test
    void load_bindsTheRequestsACasesListMakes() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: read
                    requestDefinition:
                      url: "http://x/users/{{id}}"
                    cases:
                      - name: alice
                        args:
                          id: 1
                      - name: bob
                        id: read-bob
                        args:
                          id: 2
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.requests()).extracting(Request::name).containsExactly("read [alice]", "read [bob]");
        assertThat(definitionOf(suite, 1).getUrl()).isEqualTo("http://x/users/2");
        assertThat(suite.requests().get(1).id()).isEqualTo("read-bob");
    }

    @Test
    void load_letsACaseRemoveADefaultHeader() {
        // given
        var yaml = """
                name: users
                defaults:
                  http:
                    headers:
                      X-Tenant: acme
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x
                    cases:
                      - name: with tenant
                      - name: without tenant
                        requestDefinition:
                          headers:
                            X-Tenant: !remove
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(definitionOf(suite, 0).getHeaders()).containsEntry("X-Tenant", "acme");
        assertThat(definitionOf(suite, 1).getHeaders()).doesNotContainKey("X-Tenant");
    }

    @Test
    void load_bindsTheRequestsASharedCaseSetMakesBesideTheRequestsOwnCases() {
        // given
        var yaml = """
                name: users
                requests:
                  - name: create
                    requestDefinition:
                      url: http://x/create
                      method: POST
                      body:
                        json:
                          username: "{{username}}"
                    cases:
                      - template: invalid-usernames
                      - name: taken
                        args:
                          username: alice
                """;
        var set = "cases:\n  - name: empty\n    args:\n      username: \"\"\n      password: unused\n";

        // when
        var suite = underTest.load(yaml, "file:/work/api/users.brat.yaml", only("invalid-usernames", set));

        // then
        assertThat(suite.requests()).extracting(Request::name).containsExactly("create [empty]", "create [taken]");
    }

    @Test
    void load_givesTheRequestsOfASuiteTemplatesSuiteItsDefaultsOverThoseOfTheSuiteItEndsUpIn() {
        // given
        var yaml = """
                name: shop
                defaults:
                  http:
                    headers:
                      Accept: application/json
                      X-LOB: none
                subSuites:
                  - template: flow
                """;
        var template = """
                subSuites:
                  - name: flow
                    defaults:
                      http:
                        headers:
                          X-LOB: retail
                    requests:
                      - name: create
                        requestDefinition:
                          url: http://x/orders
                """;

        // when
        var suite = underTest.load(yaml, "file:/work/api/shop.brat.yaml", only("flow", template));

        // then
        var definition = (HttpRequestDefinition)
                suite.subSuites().getFirst().requests().getFirst().requestDefinition();
        assertThat(definition.getHeaders())
                .containsEntry("Accept", "application/json")
                .containsEntry("X-LOB", "retail");
    }

    @Test
    void load_bindsTheSubSuitesACasesListMakesEachWithItsCasesDefaults() {
        // given
        var yaml = """
                name: shop
                defaults:
                  http:
                    headers:
                      X-Tenant: acme
                subSuites:
                  - name: flow
                    requests:
                      - name: create
                        requestDefinition:
                          url: "http://x/{{lob}}/orders"
                    cases:
                      - name: retail
                        args:
                          lob: retail
                        defaults:
                          http:
                            headers:
                              X-LOB: retail
                      - name: anonymous
                        args:
                          lob: public
                        defaults:
                          http:
                            headers:
                              X-Tenant: !remove
                """;

        // when
        var suite = underTest.load(yaml);

        // then
        assertThat(suite.subSuites()).extracting(Suite::name).containsExactly("flow [retail]", "flow [anonymous]");
        var retail = (HttpRequestDefinition)
                suite.subSuites().get(0).requests().getFirst().requestDefinition();
        var anonymous = (HttpRequestDefinition)
                suite.subSuites().get(1).requests().getFirst().requestDefinition();
        assertThat(retail.getUrl()).isEqualTo("http://x/retail/orders");
        assertThat(retail.getHeaders()).containsEntry("X-Tenant", "acme").containsEntry("X-LOB", "retail");
        assertThat(anonymous.getHeaders()).doesNotContainKey("X-Tenant");
    }

    @Test
    void load_hintsAtAnArgOrANameBesideTheCallForASubSuiteNameATemplateGivesAtEachUse() {
        // given
        var yaml = "name: shop\nsubSuites:\n  - template: flow\n  - template: flow\n";
        var template = "subSuites:\n  - name: order flow\n";

        // when / then
        assertThatThrownBy(() -> underTest.load(yaml, "file:/work/api/shop.brat.yaml", only("flow", template)))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("Two siblings are named 'order flow'", "arg", "'name:' beside 'template:'");
    }

    // ---------- expand ----------

    @Test
    void expand_printsTheSuiteWithItsTemplateCallsExpanded() {
        // given
        var yaml = "name: users\nrequests:\n  - template: temp-user\n";
        var template = "requests:\n  - name: create user\n    requestDefinition:\n      url: http://x/users\n";

        // when
        var printed = underTest.expand(yaml, "file:/work/api/users.brat.yaml", only("temp-user", template));

        // then
        assertThat(printed)
                .startsWith("# file:/work/api/users.brat.yaml, expanded:")
                .contains("  - name: create user\n", "      url: http://x/users\n", "used at line 3, column 5")
                .doesNotContain("template: temp-user");
    }

    @Test
    void expand_printsADocumentThatExpandsButWouldNotLoad() {
        // given - a key binding does not know
        var yaml = "name: users\nrequests:\n  - name: read\n    nmae: typo\n";

        // when
        var printed = underTest.expand(yaml, "users.brat.yaml", TemplateSource.NONE);

        // then
        assertThat(printed).contains("    nmae: typo\n");
    }

    @Test
    void expand_rejectsWhatLoadRejectsBeforeBindingNamingTheOrigin() {
        // given
        var yaml = "name: users\nrequests:\n  - template: missing\n";

        // when / then
        assertThatThrownBy(
                        () -> underTest.expand(yaml, "file:/work/api/users.brat.yaml", only("other", "requests: []\n")))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/api/users.brat.yaml: ")
                .hasMessageContaining("No template 'missing'");
    }

    @Test
    void expand_throwsForANullTemplateSource() {
        // when / then
        assertThatThrownBy(() -> underTest.expand("name: s\n", "s.brat.yaml", null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void expand_printsTextThatLoadsWithoutTemplatesAsTheSameSuite() {
        // given
        var yaml = """
                name: users
                defaults:
                  http:
                    headers:
                      Accept: application/json
                requests:
                  - template: temp-user
                  - name: read
                    requestDefinition:
                      url: "http://x/users/{{id}}"
                    cases:
                      - name: alice
                        args:
                          id: 1
                """;
        var template = "requests:\n  - name: create user\n    requestDefinition:\n      url: http://x/users\n";
        var source = only("temp-user", template);
        var loaded = underTest.load(yaml, "file:/work/api/users.brat.yaml", source);

        // when
        var printed = underTest.expand(yaml, "file:/work/api/users.brat.yaml", source);

        // then
        var reloaded = underTest.load(printed, "<printed>", TemplateSource.NONE);
        assertThat(reloaded.requests()).extracting(Request::name).containsExactly("create user", "read [alice]");
        assertThat(definitionOf(reloaded, 1).getUrl())
                .isEqualTo(definitionOf(loaded, 1).getUrl());
        assertThat(definitionOf(reloaded, 0).getHeaders())
                .isEqualTo(definitionOf(loaded, 0).getHeaders());
    }

    @Test
    void load_throwsForANullTemplateSource() {
        // when / then
        assertThatThrownBy(() -> underTest.load("name: s\n", "s.brat.yaml", null))
                .isInstanceOf(BratException.class);
    }

    /**
     * A source holding one template, at {@link #TEMPLATE_ORIGIN}.
     *
     * @param name its name
     * @param content its content
     * @return the source
     */
    private static TemplateSource only(String name, String content) {
        return asked ->
                asked.equals(name) ? Optional.of(new SourceDocument(content, TEMPLATE_ORIGIN)) : Optional.empty();
    }

    // ---------- !include ----------

    private static final String INCLUDING = """
            name: users
            requests:
              - name: create
                requestDefinition: !include create.yaml
            """;

    @Test
    void load_bindsWhatTheSuiteIncludes() {
        // when
        var suite = SuiteLoader.httpOnly()
                .load(
                        INCLUDING,
                        "file:/work/users.brat.yaml",
                        TemplateSource.NONE,
                        (path, from) -> new SourceDocument("url: http://x\nmethod: POST\n", "file:/work/create.yaml"));

        // then
        assertThat(suite.requests().getFirst().requestDefinition())
                .isInstanceOfSatisfying(
                        HttpRequestDefinition.class,
                        definition -> assertThat(definition.getMethod()).isEqualTo("POST"));
    }

    @Test
    void load_placesABindingErrorInTheIncludedFile() {
        // when / then
        assertThatThrownBy(() -> SuiteLoader.httpOnly()
                        .load(
                                INCLUDING,
                                "file:/work/users.brat.yaml",
                                TemplateSource.NONE,
                                (path, from) ->
                                        new SourceDocument("url: http://x\nmehtod: POST\n", "file:/work/create.yaml")))
                .isInstanceOf(BratException.class)
                .hasMessageStartingWith("file:/work/create.yaml: ")
                .hasMessageContaining("'mehtod'")
                .hasMessageContaining("line 2, column 1, included at file:/work/users.brat.yaml line 4, column 24");
    }

    @Test
    void load_includesNothingWithoutASource() {
        // when / then
        assertThatThrownBy(() -> SuiteLoader.httpOnly().load(INCLUDING, null, TemplateSource.NONE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'create.yaml'");
    }

    @Test
    void loadAndExpand_throwForANullIncludeSource() {
        // given
        var loader = SuiteLoader.httpOnly();

        // when / then
        assertThatThrownBy(() -> loader.load("name: a\n", null, TemplateSource.NONE, null))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> loader.expand("name: a\n", null, TemplateSource.NONE, null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void expand_printsWhatTheSuiteIncludesWithItsFile() {
        // when
        var printed = SuiteLoader.httpOnly()
                .expand(
                        INCLUDING,
                        "file:/work/users.brat.yaml",
                        TemplateSource.NONE,
                        (path, from) -> new SourceDocument("url: http://x\nmethod: POST\n", "file:/work/create.yaml"));

        // then - one comment for the included value, none for what it holds
        assertThat(printed).contains("""
                            # file:/work/create.yaml line 1, column 1, included at line 4, column 24
                            requestDefinition:
                              url: http://x
                              method: POST
                        """).doesNotContain("!include");
    }

    // ---------- patterns ----------

    @Test
    void load_bindsAPatternAsItself() {
        // when
        var suite = SuiteLoader.httpOnly().load("""
                name: users
                skipCondition: { func: matchesShape, a: x, b: !is number }
                requests:
                  - name: read
                    requestDefinition:
                      url: http://x
                    responseActions:
                      assertions:
                        - a: x
                          func: matchesShape
                          b:
                            items: !each
                              - sku: !is string
                          chain:
                            - func: matchesShape
                              b: !any
                """);

        // then
        var assertion =
                suite.requests().getFirst().responseActions().getAssertions().getFirst();
        assertThat(suite.skipCondition().getB()).isEqualTo(new ShapePattern(ShapePattern.Kind.IS, "number"));
        assertThat(assertion.getB())
                .isEqualTo(Map.of(
                        "items",
                        new ShapePattern(
                                ShapePattern.Kind.EACH,
                                List.of(Map.of("sku", new ShapePattern(ShapePattern.Kind.IS, "string"))))));
        assertThat(assertion.getChain().getFirst().getB()).isEqualTo(new ShapePattern(ShapePattern.Kind.ANY, null));
    }

    @Test
    void load_bindsAShapeFromAnIncludedFileAsIfWrittenInPlace() {
        // given
        var shape = "id: !is uuid\nnickname?: !is string\nroles: !each\n  - !is string\n";
        var suite = "name: users\nskipCondition:\n  func: matchesShape\n  a: x\n  b:";

        // when
        var included = SuiteLoader.httpOnly()
                .load(
                        suite + " !include expected/user.yaml\n",
                        "file:/work/users.brat.yaml",
                        TemplateSource.NONE,
                        (path, from) -> new SourceDocument(shape, "file:/work/expected/user.yaml"));
        var inPlace = SuiteLoader.httpOnly().load(suite + "\n" + shape.indent(4));

        // then
        assertThat(included.skipCondition().getB())
                .isEqualTo(inPlace.skipCondition().getB())
                .asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsEntry("id", new ShapePattern(ShapePattern.Kind.IS, "uuid"));
    }

    @Test
    void load_rejectsAPatternInARequestBody() {
        // when / then
        assertThatThrownBy(() -> SuiteLoader.httpOnly().load("""
                        name: users
                        requests:
                          - name: create
                            requestDefinition:
                              url: http://x
                              body:
                                json:
                                  id: !is uuid
                        """))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'!is'")
                .hasMessageEndingWith("at line 8, column 11");
    }

    // ---------- short assertions ----------

    private static final String SHORT = """
            name: users
            requests:
              - name: read
                requestDefinition:
                  url: http://x
                responseActions:
                  assertions:
                    - ${response.statusCode}: 200
                      severity: WARN
                      chain:
                        - func: isNotNull
            """;

    @Test
    void load_bindsAShortAssertionAsItsLongForm() {
        // when
        var assertion = SuiteLoader.httpOnly()
                .load(SHORT)
                .requests()
                .getFirst()
                .responseActions()
                .getAssertions()
                .getFirst();

        // then
        assertThat(assertion.getA()).isEqualTo("${response.statusCode}");
        assertThat(assertion.getFunc()).isEqualTo("matchesShape");
        assertThat(assertion.getB()).isEqualTo(new BigDecimal("200"));
        assertThat(assertion.getSeverity()).isEqualTo(AssertionSeverity.WARN);
        assertThat(assertion.getChain()).hasSize(1);
    }

    @Test
    void expand_printsAShortAssertionInItsLongForm() {
        // when / then
        assertThat(SuiteLoader.httpOnly().expand(SHORT, null, TemplateSource.NONE))
                .contains("func: matchesShape")
                .contains("b: 200")
                .doesNotContain("${response.statusCode}\": ", "${response.statusCode}: ");
    }

    @Test
    void load_rejectsTheShortFormWhereNoAssertionStands() {
        // when / then
        assertThatThrownBy(() -> SuiteLoader.httpOnly().load("name: users\nskipCondition:\n  ${env.stage}: prod\n"))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("Unknown key '${env.stage}'")
                .hasMessageEndingWith("at line 3, column 3");
    }
}
