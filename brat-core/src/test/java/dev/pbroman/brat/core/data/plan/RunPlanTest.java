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
import dev.pbroman.brat.core.data.TestSuite;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunPlanTest {

    private static final TestSuite SUITE =
            new TestSuite("s", null, null, null, null, null, null, null, null, null, null, null);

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
    void selectedCount_countsTheSelectedMainRequestsOnly() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, REQUESTS).selectedCount()).isEqualTo(2);
    }

    @Test
    void requestCount_countsEveryMainRequestSelectedOrNot() {
        // when / then
        assertThat(new RunPlan(SUITE, Selector.ALL, REQUESTS).requestCount()).isEqualTo(3);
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
