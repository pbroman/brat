/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.plan;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunPlanTest {

    private static final Suite SUITE = new Suite("s", null, null, null, null, null, null, null, null, null, null, null);

    private static final List<PlannedRequest> REQUESTS = List.of(
            request("log in", Phase.SETUP, true),
            request("a", Phase.MAIN, true, "smoke"),
            request("b", Phase.MAIN, false, "slow"),
            request("c", Phase.MAIN, true),
            request("log out", Phase.TEARDOWN, true, "teardown-only"));

    private static PlannedRequest request(String name, Phase phase, boolean selected, String... tags) {
        return new PlannedRequest("s/" + name, null, name, phase, Set.of(tags), null, selected);
    }

    @Test
    void selectedRequests_areThoseOfEveryPhaseInThePlansOrder() {
        // when
        var selected = new RunPlan(SUITE, Selector.ALL, REQUESTS).selectedRequests();

        // then
        assertThat(selected).extracting(PlannedRequest::name).containsExactly("log in", "a", "c", "log out");
        assertThatThrownBy(selected::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void selectedRequests_isEmptyWhenNothingIsSelected() {
        // given
        var plan = new RunPlan(SUITE, Selector.ALL, List.of(request("b", Phase.MAIN, false)));

        // when / then
        assertThat(plan.selectedRequests()).isEmpty();
    }

    @Test
    void selectedCount_countsTheSelectedRequestsOfEveryPhase() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, REQUESTS).selectedCount()).isEqualTo(4);
    }

    @Test
    void requestCount_countsEveryRequestSelectedOrNot() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, REQUESTS).requestCount()).isEqualTo(5);
    }

    @Test
    void unmatchedExcludedTags_listsTheExcludedTagsNoMainRequestCarriesInTheSelectorsOrder() {
        // given - slow is carried by an unselected main request, which still counts as carrying it
        var selector = Selector.ALL.excludingTags("wip", "slow", "teardown-only", "flaky");

        // when
        var unmatched = new RunPlan(SUITE, selector, REQUESTS).unmatchedExcludedTags();

        // then
        assertThat(unmatched).containsExactly("wip", "teardown-only", "flaky");
    }

    @Test
    void taggableRequests_areTheMainOnesAndThoseOfSuitesWithNoMainRequestSelectedOrNot() {
        // given
        var seed = new PlannedRequest("s/seed/create", null, "create", Phase.SETUP, Set.of("data"), null, false);
        var requests = new ArrayList<>(REQUESTS);
        requests.add(seed);
        var plan = new RunPlan(SUITE, Selector.ALL.excludingTags("data"), requests);

        // when
        var taggable = plan.taggableRequests();

        // then
        assertThat(taggable).extracting(PlannedRequest::name).containsExactly("a", "b", "c", "create");
        assertThatThrownBy(taggable::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThat(plan.unmatchedExcludedTags()).isEmpty();
    }

    @Test
    void taggableRequests_leavesOutASetupRequestWhosePathNamesNoSuite() {
        // given
        var stray = new PlannedRequest("x", null, "x", Phase.SETUP, Set.of("data"), null, true);

        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, List.of(stray)).taggableRequests())
                .isEmpty();
    }

    @Test
    void constructor_refusesANullSuiteOrSelector() {
        // when / then
        assertThatThrownBy(() -> new RunPlan(null, Selector.ALL, List.of())).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new RunPlan(SUITE, null, List.of())).isInstanceOf(BratException.class);
    }

    @Test
    void unmatchedExcludedTags_isEmptyWhenNothingIsExcluded() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, REQUESTS).unmatchedExcludedTags())
                .isEmpty();
    }

    @Test
    void requests_isAnUnmodifiableCopy() {
        // given
        var requests = new ArrayList<>(REQUESTS);
        var plan = new RunPlan(SUITE, Selector.ALL, requests);

        // when
        requests.clear();

        // then
        assertThat(plan.requests()).hasSize(5);
        assertThatThrownBy(() -> plan.requests().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void requests_areEmptyForNull() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, null).requests()).isEmpty();
    }

    @Test
    void suitePaths_areThoseOfEverySuiteAroundTheRequestTheRootFirst() {
        // given
        var planned = new PlannedRequest("s/sub/deeper/x", null, "x", Phase.MAIN, null, null, true);

        // when
        var suitePaths = planned.suitePaths();

        // then
        assertThat(suitePaths).containsExactly("s", "s/sub", "s/sub/deeper");
        assertThatThrownBy(suitePaths::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void suitePaths_isEmptyForAPathNamingNoSuite() {
        // when / then
        assertThat(new PlannedRequest("x", null, "x", Phase.MAIN, null, null, true).suitePaths())
                .isEmpty();
    }

    @Test
    void tags_areAnUnmodifiableCopyInTheirOrder() {
        // given
        var tags = new LinkedHashSet<>(List.of("b", "a", "c"));
        var planned = new PlannedRequest("s/x", null, "x", Phase.MAIN, tags, null, true);

        // when
        tags.clear();

        // then
        assertThat(planned.tags()).containsExactly("b", "a", "c");
        assertThatThrownBy(() -> planned.tags().add("d")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void tags_areEmptyForNull() {
        // when / then
        assertThat(new PlannedRequest("s/x", null, "x", Phase.MAIN, null, null, true).tags())
                .isEmpty();
    }
}
