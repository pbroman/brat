/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.runner.RunPlanner;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DryRunRendererTest {

    private static final Condition LEGACY = new Condition("isTrue", "${vars.legacy}");

    /** A root with setup and teardown around two sub-suites, one of them nested deeper. */
    private static final Suite SHOP = suite(
            "shop",
            List.of(request("log in", Phase.SETUP), request("clean up", Phase.TEARDOWN)),
            suite("orders", List.of(request("create", Phase.MAIN, "smoke"), request("read it back", Phase.MAIN))),
            suite("admin", List.of(), suite("users", List.of(request("list users", Phase.MAIN, "smoke")))));

    // --- tree ---

    @Test
    void tree_listsTheSelectedRequestsUnderTheirSuitesInTheOrderOfTheRun() {
        // when - the teardown stands after the sub-suites, where it runs, and its suite is not named again
        var lines = DryRunRenderer.tree(RunPlanner.plan(Selector.ALL, SHOP));

        // then
        assertThat(lines)
                .containsExactly(
                        "shop",
                        "  RUN    log in [setup]",
                        "  orders",
                        "    RUN    create               smoke",
                        "    RUN    read it back",
                        "  admin",
                        "    users",
                        "      RUN    list users         smoke",
                        "  RUN    clean up [teardown]",
                        "-----",
                        "selected       5 of 5 requests   all",
                        "DRY RUN");
    }

    @Test
    void tree_leavesOutWhatIsNotSelectedAndTheSuitesHoldingNothingSelected() {
        // when
        var lines = DryRunRenderer.tree(RunPlanner.plan(Selector.ALL.selecting("shop/admin"), SHOP));

        // then
        assertThat(lines)
                .containsExactly(
                        "shop",
                        "  RUN    log in [setup]",
                        "  admin",
                        "    users",
                        "      RUN    list users         smoke",
                        "  RUN    clean up [teardown]",
                        "-----",
                        "selected       3 of 5 requests   select shop/admin",
                        "DRY RUN");
    }

    @Test
    void tree_startsTheTagsFourSpacesAfterTheLongestRequestInOneColumn() {
        // when
        var lines = DryRunRenderer.tree(plan(
                planned("s/a", Phase.MAIN, null, "smoke", "owner:x"),
                planned("s/a much longer name", Phase.MAIN, null, "slow"),
                planned("s/sub/b", Phase.MAIN, null, "wip")));

        // then - several tags in the plan's order
        assertThat(lines)
                .contains(
                        "  RUN    a                     smoke, owner:x",
                        "  RUN    a much longer name    slow",
                        "    RUN    b                   wip");
    }

    @Test
    void tree_countsASetupRequestTowardsTheColumnButShowsNoTagsForIt() {
        // when
        var lines = DryRunRenderer.tree(
                plan(planned("s/log in", Phase.SETUP, null, "owner:x"), planned("s/a", Phase.MAIN, null, "owner:x")));

        // then
        assertThat(lines).contains("  RUN    log in [setup]", "  RUN    a                 owner:x");
    }

    @Test
    void tree_showsTheTagsOfASetupRequestWhoseSuiteHoldsNoMainRequest() {
        // when
        var lines = DryRunRenderer.tree(plan(planned("s/create", Phase.SETUP, null, "data")));

        // then
        assertThat(lines).contains("  RUN    create [setup]    data");
    }

    @Test
    void tree_showsASkipConditionAsAuthoredAfterTheTags() {
        // when
        var lines = DryRunRenderer.tree(plan(
                planned("s/a", Phase.MAIN, LEGACY, "smoke"),
                planned("s/b", Phase.MAIN, new Condition("isEqualTo", "${env.stage}", "prod"))));

        // then - without tags it follows the name
        assertThat(lines)
                .contains(
                        "  RUN    a    smoke   (skip if ${vars.legacy} isTrue)",
                        "  RUN    b   (skip if ${env.stage} isEqualTo prod)");
    }

    @Test
    void tree_showsTheSkipConditionOfASetupRequest() {
        // when
        var lines = DryRunRenderer.tree(plan(planned("s/log in", Phase.SETUP, LEGACY)));

        // then
        assertThat(lines).contains("  RUN    log in [setup]   (skip if ${vars.legacy} isTrue)");
    }

    @Test
    void tree_endsWithTheSummaryAloneWhenThePlanRunsNothing() {
        // when - a suite with no requests is a valid full run
        var lines = DryRunRenderer.tree(plan());

        // then
        assertThat(lines).containsExactly("-----", "selected       0 of 0 requests   all", "DRY RUN");
    }

    // --- paths ---

    @Test
    void paths_listsTheSelectedRequestsOfEveryPhaseInTheOrderOfTheRun() {
        // when
        var paths = DryRunRenderer.paths(RunPlanner.plan(Selector.ALL.tagged("smoke"), SHOP));

        // then
        assertThat(paths)
                .containsExactly("shop/log in", "shop/orders/create", "shop/admin/users/list users", "shop/clean up");
    }

    @Test
    void paths_listsASetupRequestSelectedAlone() {
        // when
        var paths = DryRunRenderer.paths(RunPlanner.plan(Selector.ALL.selecting("shop/log in"), SHOP));

        // then
        assertThat(paths).containsExactly("shop/log in");
    }

    @Test
    void paths_selectWhatThePlanDoesWhenAllAreSelected() {
        // given
        var plan = RunPlanner.plan(Selector.ALL.tagged("smoke"), SHOP);

        // when
        var paths = DryRunRenderer.paths(plan);

        // then
        var again = RunPlanner.plan(Selector.ALL.selecting(paths.toArray(String[]::new)), SHOP);
        assertThat(again.requests()).isEqualTo(plan.requests());
    }

    @Test
    void paths_isEmptyForAPlanThatRunsNothing() {
        // when / then
        assertThat(DryRunRenderer.paths(plan())).isEmpty();
    }

    // --- fixtures ---

    private static Suite suite(String name, List<Request> requests, Suite... subSuites) {
        return new Suite(name, null, null, null, null, null, null, null, null, null, requests, List.of(subSuites));
    }

    private static Request request(String name, Phase phase, String... tags) {
        return new Request(name, null, null, List.of(tags), null, null, null, null, phase, null, null, null, null);
    }

    private static PlannedRequest planned(String path, Phase phase, Condition skipCondition, String... tags) {
        var name = path.substring(path.lastIndexOf('/') + 1);
        return new PlannedRequest(path, null, name, phase, new LinkedHashSet<>(List.of(tags)), skipCondition, true);
    }

    private static RunPlan plan(PlannedRequest... requests) {
        return new RunPlan(suite("s", List.of()), Selector.ALL, new ArrayList<>(List.of(requests)));
    }
}
