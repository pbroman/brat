/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering;

import java.util.List;
import java.util.Set;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.plan.Selector;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportLayoutTest {

    @Test
    void indent_isOneStepPerSuiteAboveTheNode() {
        // when / then
        assertThat(ReportLayout.indent("root")).isEmpty();
        assertThat(ReportLayout.indent("root/child")).isEqualTo("  ");
        assertThat(ReportLayout.indent("root/child/request")).isEqualTo("    ");
    }

    @Test
    void requestLine_padsTheMarkerSoThatNamesLineUp() {
        // when / then
        assertThat(ReportLayout.requestLine("RUN", "log in", Phase.SETUP)).isEqualTo("RUN    log in [setup]");
        assertThat(ReportLayout.requestLine("ERROR", "read", Phase.MAIN)).isEqualTo("ERROR  read");
    }

    @Test
    void named_addsThePhaseOfASetupOrTeardownRequest() {
        // when / then
        assertThat(ReportLayout.named("a", Phase.SETUP)).isEqualTo("a [setup]");
        assertThat(ReportLayout.named("a", Phase.MAIN)).isEqualTo("a");
        assertThat(ReportLayout.named("a", Phase.TEARDOWN)).isEqualTo("a [teardown]");
    }

    @Test
    void row_putsTheLabelAndTheTotalInColumns() {
        // when / then
        assertThat(ReportLayout.row("requests", 5)).isEqualTo("requests       5");
        assertThat(ReportLayout.row("assertions", 1234)).isEqualTo("assertions  1234");
    }

    @Test
    void selected_countsEveryPhaseAndDescribesTheSelector() {
        // given
        var suite = new Suite("s", null, null, null, null, null, null, null, null, null, null, null);
        var requests = List.of(
                new PlannedRequest("s/log in", null, "log in", Phase.SETUP, Set.of(), null, true),
                new PlannedRequest("s/a", null, "a", Phase.MAIN, Set.of("smoke"), null, true),
                new PlannedRequest("s/b", null, "b", Phase.MAIN, Set.of(), null, false));

        // when
        var row = ReportLayout.selected(new RunPlan(suite, Selector.ALL.tagged("smoke"), requests));

        // then
        assertThat(row).isEqualTo("selected       2 of 3 requests   tag smoke");
    }
}
