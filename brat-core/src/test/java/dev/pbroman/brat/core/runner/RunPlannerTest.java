/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.List;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.loader.SuiteLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class RunPlannerTest {

    /**
     * One suite for every planning test. In walk order its requests are: log in; happy path's prepare,
     * create an order, read it back, clean up; refusals' create refuses [empty], create refuses [blank],
     * Get Items [DEPRECATED], X, X [beta]; checkout [visa]'s open cart, pay; checkout [paypal]'s open cart,
     * pay; log out.
     */
    private static final Suite SUITE = SuiteLoader.httpOnly().load("""
            name: order api
            tags: [owner:orders]
            requests:
              - name: log in
                phase: setup
                requestDefinition: {url: http://x}
              - name: log out
                phase: teardown
                requestDefinition: {url: http://x}
            subSuites:
              - name: happy path
                tags: [smoke]
                requests:
                  - name: prepare
                    phase: setup
                    requestDefinition: {url: http://x}
                  - name: create an order
                    id: create-order
                    tags: [smoke]
                    requestDefinition: {url: http://x}
                  - name: read it back
                    tags: [slow]
                    skipCondition:
                      a: "${vars.legacy}"
                      func: isTrue
                    requestDefinition: {url: http://x}
                  - name: clean up
                    phase: teardown
                    requestDefinition: {url: http://x}
              - name: refusals
                requests:
                  - name: create refuses
                    tags: [smoke]
                    requestDefinition: {url: http://x}
                    cases:
                      - name: empty
                      - name: blank
                  - name: Get Items [DEPRECATED]
                    requestDefinition: {url: http://x}
                  - name: X
                    requestDefinition: {url: http://x}
                  - name: X [beta]
                    requestDefinition: {url: http://x}
              - name: checkout
                cases:
                  - name: visa
                  - name: paypal
                requests:
                  - name: open cart
                    phase: setup
                    requestDefinition: {url: http://x}
                  - name: pay
                    requestDefinition: {url: http://x}
            """);

    private static final String ROOT = "order api";
    private static final String LOG_IN = "order api/log in";
    private static final String LOG_OUT = "order api/log out";
    private static final String PREPARE = "order api/happy path/prepare";
    private static final String CREATE = "order api/happy path/create an order";
    private static final String READ = "order api/happy path/read it back";
    private static final String CLEAN_UP = "order api/happy path/clean up";
    private static final String REFUSE_EMPTY = "order api/refusals/create refuses [empty]";
    private static final String REFUSE_BLANK = "order api/refusals/create refuses [blank]";
    private static final String GET_ITEMS = "order api/refusals/Get Items [DEPRECATED]";
    private static final String X = "order api/refusals/X";
    private static final String X_BETA = "order api/refusals/X [beta]";
    private static final String VISA_CART = "order api/checkout [visa]/open cart";
    private static final String VISA_PAY = "order api/checkout [visa]/pay";
    private static final String PAYPAL_CART = "order api/checkout [paypal]/open cart";
    private static final String PAYPAL_PAY = "order api/checkout [paypal]/pay";

    private static List<String> selected(RunPlan plan) {
        return plan.requests().stream()
                .filter(PlannedRequest::selected)
                .map(PlannedRequest::path)
                .toList();
    }

    private static PlannedRequest planned(RunPlan plan, String path) {
        return plan.requests().stream()
                .filter(request -> request.path().equals(path))
                .findFirst()
                .orElseThrow(() -> new AssertionError("not planned: " + path));
    }

    // --- the plan of everything ---

    @Test
    void plan_listsEveryRequestInTheOrderTheRunReachesThemAllSelectedForAll() {
        // when
        var plan = RunPlanner.plan(Selector.ALL, SUITE);

        // then - in each suite: setup, main, sub-suites, teardown
        assertThat(plan.requests())
                .extracting(PlannedRequest::path, PlannedRequest::selected)
                .containsExactly(
                        tuple(LOG_IN, true),
                        tuple(PREPARE, true),
                        tuple(CREATE, true),
                        tuple(READ, true),
                        tuple(CLEAN_UP, true),
                        tuple(REFUSE_EMPTY, true),
                        tuple(REFUSE_BLANK, true),
                        tuple(GET_ITEMS, true),
                        tuple(X, true),
                        tuple(X_BETA, true),
                        tuple(VISA_CART, true),
                        tuple(VISA_PAY, true),
                        tuple(PAYPAL_CART, true),
                        tuple(PAYPAL_PAY, true),
                        tuple(LOG_OUT, true));
    }

    @Test
    void plan_selectsTheSetupAndTeardownOfASuiteWithNoMainRequestForAll() {
        // given
        var suite = SuiteLoader.httpOnly().load("""
                name: s
                subSuites:
                  - name: housekeeping
                    requests:
                      - name: reset
                        phase: setup
                        requestDefinition: {url: http://x}
                """);

        // when
        var plan = RunPlanner.plan(Selector.ALL, suite);

        // then
        assertThat(selected(plan)).containsExactly("s/housekeeping/reset");
    }

    @Test
    void plan_plansAnEmptySuiteForAllWithoutError() {
        // given
        var suite = SuiteLoader.httpOnly().load("name: s");

        // when
        var plan = RunPlanner.plan(Selector.ALL, suite);

        // then
        assertThat(plan.requests()).isEmpty();
    }

    @Test
    void plan_holdsTheSuiteAndTheSelectorItWasPlannedWith() {
        // given
        var selector = Selector.ALL.tagged("slow");

        // when
        var plan = RunPlanner.plan(selector, SUITE);

        // then
        assertThat(plan.suite()).isSameAs(SUITE);
        assertThat(plan.selector()).isSameAs(selector);
    }

    @Test
    void plan_givesEachRequestItsIdNamePhaseAndAuthoredSkipCondition() {
        // when
        var plan = RunPlanner.plan(Selector.ALL, SUITE);

        // then
        var create = planned(plan, CREATE);
        assertThat(create.id()).isEqualTo("create-order");
        assertThat(create.name()).isEqualTo("create an order");
        assertThat(create.phase()).isEqualTo(Phase.MAIN);
        assertThat(create.skipCondition()).isNull();
        assertThat(planned(plan, PREPARE).phase()).isEqualTo(Phase.SETUP);
        assertThat(planned(plan, READ).skipCondition().getA()).isEqualTo("${vars.legacy}");
    }

    @Test
    void plan_givesEffectiveTagsTheRootsFirstThenEachSuitesThenTheRequestsOwnEachOnce() {
        // when
        var plan = RunPlanner.plan(Selector.ALL, SUITE);

        // then - create an order repeats its suite's smoke
        assertThat(planned(plan, READ).tags()).containsExactly("owner:orders", "smoke", "slow");
        assertThat(planned(plan, CREATE).tags()).containsExactly("owner:orders", "smoke");
        assertThat(planned(plan, X).tags()).containsExactly("owner:orders");
    }

    @Test
    void plan_givesASetupOrTeardownRequestItsSuitesTags() {
        // when
        var plan = RunPlanner.plan(Selector.ALL, SUITE);

        // then
        assertThat(planned(plan, PREPARE).tags()).containsExactly("owner:orders", "smoke");
        assertThat(planned(plan, LOG_OUT).tags()).containsExactly("owner:orders");
    }

    // --- paths ---

    @Test
    void plan_selectsARequestByItsPathWithTheSetupAndTeardownOfEverySuiteAboveIt() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(CREATE), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, CREATE, CLEAN_UP, LOG_OUT);
    }

    @Test
    void plan_selectsEveryMainRequestBeneathASuitesPath() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("order api/refusals"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, REFUSE_EMPTY, REFUSE_BLANK, GET_ITEMS, X, X_BETA, LOG_OUT);
    }

    @Test
    void plan_selectsEverythingForTheRootsPath() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(ROOT), SUITE);

        // then
        assertThat(plan.requests()).allMatch(PlannedRequest::selected);
    }

    @Test
    void plan_selectsWhatAnyOfSeveralPathsSelects() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(READ, X), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, READ, CLEAN_UP, X, LOG_OUT);
    }

    @Test
    void plan_selectsEveryCaseOfARequestByTheNameTheyWereWrittenUnder() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("order api/refusals/create refuses"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, REFUSE_EMPTY, REFUSE_BLANK, LOG_OUT);
    }

    @Test
    void plan_selectsOneCaseByItsFullName() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(REFUSE_BLANK), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, REFUSE_BLANK, LOG_OUT);
    }

    @Test
    void plan_prefersTheExactNameOverTheCaseFallback() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(X), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, X, LOG_OUT);
    }

    @Test
    void plan_takesABracketedNameThatIsNoCaseThroughTheFallback() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("order api/refusals/Get Items"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, GET_ITEMS, LOG_OUT);
    }

    @Test
    void plan_fallsBackOnlyToANameThatClosesItsBracket() {
        // given
        var suite = SuiteLoader.httpOnly().load("""
                name: s
                requests:
                  - name: Get Items [old
                    requestDefinition: {url: http://x}
                """);

        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("s/Get Items"), suite))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'Get Items'");
    }

    @Test
    void plan_followsEveryCaseOfASubSuiteThroughTheFallbackAndOnDown() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("order api/checkout/pay"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, VISA_CART, VISA_PAY, PAYPAL_CART, PAYPAL_PAY, LOG_OUT);
    }

    @Test
    void plan_matchesAPathBySegmentsNeverByAPartOfAName() {
        // when / then - "happy" is the start of "happy path", not a name
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("order api/happy"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'happy'");
    }

    // --- tags ---

    @Test
    void plan_selectsTheMainRequestsCarryingATagWithTheSetupAndTeardownAboveThem() {
        // when - checkout's open cart does not run: nothing beneath checkout is selected
        var plan = RunPlanner.plan(Selector.ALL.tagged("slow"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, READ, CLEAN_UP, LOG_OUT);
    }

    @Test
    void plan_selectsByATagASuiteGivesItsRequests() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.tagged("owner:orders"), SUITE);

        // then
        assertThat(plan.requests()).allMatch(PlannedRequest::selected);
    }

    @Test
    void plan_selectsWhatCarriesAnyOfSeveralTags() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.tagged("slow", "smoke"), SUITE);

        // then
        assertThat(selected(plan))
                .containsExactly(LOG_IN, PREPARE, CREATE, READ, CLEAN_UP, REFUSE_EMPTY, REFUSE_BLANK, LOG_OUT);
    }

    @Test
    void plan_excludesARequestCarryingAnExcludedTagWhateverElseSelectsIt() {
        // when
        var plan = RunPlanner.plan(
                Selector.ALL.selecting("order api/happy path").tagged("smoke").excludingTags("slow"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, CREATE, CLEAN_UP, LOG_OUT);
    }

    @Test
    void plan_selectsOnlyWhatBothAPathAndATagSelect() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("order api/refusals").tagged("smoke"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, REFUSE_EMPTY, REFUSE_BLANK, LOG_OUT);
    }

    // --- setup and teardown selected by their own path ---

    @Test
    void plan_runsASetupRequestSelectedByItsPathWithoutItsSuitesOtherSetupAndTeardown() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(PREPARE), SUITE);

        // then - the root's log in and log out still run around it
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, LOG_OUT);
    }

    @Test
    void plan_runsATeardownRequestSelectedByItsPathWithoutItsSuitesSetup() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting(CLEAN_UP), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, CLEAN_UP, LOG_OUT);
    }

    @Test
    void plan_runsASetupRequestSelectedByItsPathWhateverTheTags() {
        // when
        var plan =
                RunPlanner.plan(Selector.ALL.selecting(PREPARE).tagged("smoke").excludingTags("smoke"), SUITE);

        // then
        assertThat(selected(plan)).containsExactly(LOG_IN, PREPARE, LOG_OUT);
    }

    // --- what fails ---

    @Test
    void plan_throwsForAPathMatchingNothingNamingTheSegmentAndWhatTheNodeAboveItHolds() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("order api/hapy path/create an order"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll(
                        "'hapy path'", "'order api'", "log in", "log out", "happy path", "refusals", "checkout [visa]");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "log in",
                "happy path",
                "happy path/read it back",
                "refusals/create refuses",
                "refusals/create refuses [empty]",
                "checkout/pay"
            })
    void plan_selectsTheSameWithoutTheRootsNameAsWithIt(String path) {
        // when
        var without = RunPlanner.plan(Selector.ALL.selecting(path), SUITE);
        var with = RunPlanner.plan(Selector.ALL.selecting(ROOT + "/" + path), SUITE);

        // then
        assertThat(selected(without)).isNotEmpty().isEqualTo(selected(with));
    }

    /** A root holding a suite of its own name, which holds a request the root has too. */
    private static final Suite NAMESAKE = SuiteLoader.httpOnly().load("""
            name: orders
            requests:
              - name: create
                requestDefinition: {url: http://x}
            subSuites:
              - name: orders
                requests:
                  - name: create
                    requestDefinition: {url: http://x}
                  - name: read
                    requestDefinition: {url: http://x}
            """);

    @Test
    void plan_matchesFromTheRootFirstWhenASuiteInItHasItsName() {
        // when
        var root = RunPlanner.plan(Selector.ALL.selecting("orders"), NAMESAKE);
        var request = RunPlanner.plan(Selector.ALL.selecting("orders/create"), NAMESAKE);

        // then
        assertThat(selected(root)).containsExactly("orders/create", "orders/orders/create", "orders/orders/read");
        assertThat(selected(request)).containsExactly("orders/create");
    }

    @Test
    void plan_matchesFromWhatTheRootHoldsWhenTheRootsNameLeadsNowhere() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.selecting("orders/read"), NAMESAKE);

        // then
        assertThat(selected(plan)).containsExactly("orders/orders/read");
    }

    @Test
    void plan_reportsAPathBeginningWithTheRootsNameAsMatchedFromTheRoot() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("orders/delete"), NAMESAKE))
                .isInstanceOf(BratException.class)
                .hasMessage("The path 'orders/delete' matches nothing: 'orders' has no request or suite named"
                        + " 'delete'. It holds: create, orders");
    }

    @Test
    void plan_throwsForAFirstSegmentTheRootDoesNotHoldSayingWhatItHolds() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("hapy path/read it back"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessage("The path 'hapy path/read it back' matches nothing: 'order api' has no request or suite"
                        + " named 'hapy path'. It holds: log in, happy path, refusals, checkout [visa],"
                        + " checkout [paypal], log out");
    }

    @Test
    void plan_throwsForASegmentBeneathARequest() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting(CREATE + "/more"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'more'", "'" + CREATE + "'");
    }

    @Test
    void plan_namesTheFirstNodeInRunOrderWhenTheSegmentBeforeMatchedSeveral() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting("order api/checkout/py"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContainingAll("'py'", "'order api/checkout [visa]'", "open cart", "pay");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/order api/refusals", "order api/refusals/", "order api//refusals", ""})
    void plan_throwsForAPathWithAnEmptySegment(String path) {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.selecting(path), SUITE))
                .isInstanceOf(BratException.class);
    }

    @Test
    void plan_reportsTheFirstPathMatchingNothingInTheOrderGiven() {
        // when / then
        assertThatThrownBy(
                        () -> RunPlanner.plan(Selector.ALL.selecting(X, "order api/first", "order api/second"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'first'")
                .hasMessageNotContaining("'second'");
    }

    @Test
    void plan_throwsForATagNoMainRequestCarriesQuotingIt() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(Selector.ALL.tagged("slow", "smok"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'smok'");
    }

    @Test
    void plan_checksThePathsBeforeTheTags() {
        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(
                        Selector.ALL.selecting("order api/nowhere").tagged("smok"), SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'nowhere'")
                .hasMessageNotContaining("'smok'");
    }

    @Test
    void plan_acceptsAnExcludedTagNoRequestCarries() {
        // when / then
        assertThatCode(() -> RunPlanner.plan(Selector.ALL.excludingTags("flakey"), SUITE))
                .doesNotThrowAnyException();
    }

    @Test
    void plan_throwsWhenEveryPathAndTagMatchesButNoRequestIsLeftSayingWhatWasSelected() {
        // given - read it back is the only slow request, and it carries smoke
        var selector = Selector.ALL.tagged("slow").excludingTags("smoke");

        // when / then
        assertThatThrownBy(() -> RunPlanner.plan(selector, SUITE))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("tag slow · not tag smoke");
    }

    // --- suites with no main request ---

    /** A suite holding only setup beside one with a main request, and only teardown nested beneath setup. */
    private static final Suite SEEDED = SuiteLoader.httpOnly().load("""
            name: s
            requests:
              - name: log in
                phase: setup
                requestDefinition: {url: http://x}
            subSuites:
              - name: seed
                tags: [data]
                requests:
                  - name: create tenant
                    phase: setup
                    requestDefinition: {url: http://x}
                subSuites:
                  - name: old
                    tags: [wip]
                    requests:
                      - name: purge
                        phase: teardown
                        requestDefinition: {url: http://x}
              - name: work
                requests:
                  - name: prepare
                    phase: setup
                    requestDefinition: {url: http://x}
                  - name: read
                    tags: [slow]
                    requestDefinition: {url: http://x}
            """);

    @Test
    void plan_keepsTheSetupOfASuiteWithNoMainRequestWhenItsTagsAreNotExcluded() {
        // when
        var unmatched = RunPlanner.plan(Selector.ALL.excludingTags("flakey"), SEEDED);
        var matched = RunPlanner.plan(Selector.ALL.excludingTags("wip", "slow"), SEEDED);

        // then - "prepare" has a main request to run with, and that one is excluded
        assertThat(selected(unmatched))
                .containsExactly(
                        "s/log in", "s/seed/create tenant", "s/seed/old/purge", "s/work/prepare", "s/work/read");
        assertThat(selected(matched)).containsExactly("s/log in", "s/seed/create tenant");
    }

    @Test
    void plan_selectsASuiteWithNoMainRequestByItsPathWithTheSetupAboveIt() {
        // when
        var seed = RunPlanner.plan(Selector.ALL.selecting("s/seed"), SEEDED);
        var nested = RunPlanner.plan(Selector.ALL.selecting("s/seed/old"), SEEDED);

        // then
        assertThat(selected(seed)).containsExactly("s/log in", "s/seed/create tenant", "s/seed/old/purge");
        assertThat(selected(nested)).containsExactly("s/log in", "s/seed/create tenant", "s/seed/old/purge");
    }

    @Test
    void plan_selectsASuiteWithNoMainRequestByATagItCarries() {
        // when
        var plan = RunPlanner.plan(Selector.ALL.tagged("data").excludingTags("wip"), SEEDED);

        // then
        assertThat(selected(plan)).containsExactly("s/log in", "s/seed/create tenant");
    }

    @Test
    void plan_leavesASuiteWithNoMainRequestOutOfASelectionElsewhere() {
        // when / then
        assertThat(selected(RunPlanner.plan(Selector.ALL.selecting("s/work"), SEEDED)))
                .containsExactly("s/log in", "s/work/prepare", "s/work/read");
        assertThat(selected(RunPlanner.plan(Selector.ALL.tagged("slow"), SEEDED)))
                .containsExactly("s/log in", "s/work/prepare", "s/work/read");
    }
}
