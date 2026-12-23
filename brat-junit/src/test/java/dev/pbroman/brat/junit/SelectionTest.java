/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.junit;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Properties;

import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.PlannedRequest;
import dev.pbroman.brat.core.data.plan.Selector;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SelectionTest {

    private static final Suite SUITE = suite(
            request("log in", Phase.SETUP),
            request("read", Phase.MAIN, "smoke"),
            request("read slowly", Phase.MAIN, "smoke", "slow"),
            request("refund", Phase.MAIN, "wip"));

    // --- the test's own choice ---

    @Test
    void resolve_runsTheWholeSuiteWhenNothingChooses() {
        // when
        var selection = resolve(Selector.ALL, none(), none());

        // then
        assertThat(selection.skipReason()).isNull();
        assertThat(selection.plan().selector().selectsAll()).isTrue();
    }

    @Test
    void resolve_runsWhatTheTestChooses() {
        // when
        var selection = resolve(Selector.ALL.tagged("smoke").excludingTags("slow"), none(), none());

        // then
        assertThat(names(selection)).containsExactly("log in", "read");
    }

    @Test
    void resolve_throwsWhenTheTestsOwnChoiceSelectsNothing() {
        // when / then - whatever the configuration
        assertThatThrownBy(() -> resolve(Selector.ALL.tagged("smok"), excluding("wip"), none()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'smok'");
        assertThatThrownBy(() -> resolve(Selector.ALL.tagged("wip").excludingTags("wip"), none(), none()))
                .isInstanceOf(BratException.class);
    }

    @Test
    void resolve_warnsAboutATagTheTestExcludesAndNoRequestCarries() {
        // when
        var logged = logged(() -> resolve(Selector.ALL.excludingTags("flakey"), none(), none()));

        // then
        assertThat(logged).contains("WARN", "'flakey'", "'orders'");
    }

    // --- brat.excludeTags ---

    @Test
    void resolve_excludesTheConfiguredTagsAsWellAsTheTestsOwn() {
        // when
        var selection = resolve(Selector.ALL.excludingTags("wip"), excluding("slow"), none());

        // then
        assertThat(names(selection)).containsExactly("log in", "read");
    }

    @Test
    void resolve_narrowsWhatTheTestsTagsSelect() {
        // when
        var selection = resolve(Selector.ALL.tagged("smoke"), none(), excluding("slow"));

        // then
        assertThat(names(selection)).containsExactly("log in", "read");
    }

    @Test
    void resolve_readsSeveralTagsIgnoringBlanksAndEmptyEntries() {
        // when
        var selection = resolve(Selector.ALL, excluding(" slow , ,wip,"), none());

        // then
        assertThat(names(selection)).containsExactly("log in", "read");
    }

    @Test
    void resolve_letsASystemPropertyReplaceTheFileEvenWhenItIsEmpty() {
        // when
        var replaced = resolve(Selector.ALL, excluding("slow"), excluding("wip"));
        var emptied = resolve(Selector.ALL, excluding(""), excluding("wip"));

        // then
        assertThat(names(replaced)).containsExactly("log in", "read", "refund");
        assertThat(names(emptied)).containsExactly("log in", "read", "read slowly", "refund");
    }

    @Test
    void resolve_keepsTheTestsOwnPlanWhenNoRequestCarriesAConfiguredTagAndWarnsOfNothing() {
        // when - every suite sees the configuration, so not carrying the tag is ordinary
        var logged = logged(() -> assertThat(resolve(Selector.ALL, excluding("flaky"), none())
                        .plan()
                        .selector()
                        .selectsAll())
                .isTrue());

        // then
        assertThat(logged).isEmpty();
    }

    @Test
    void resolve_keepsASuiteWithoutMainRequestsWhateverIsConfigured() {
        // given - it has no request to carry a tag, so the configuration does not concern it
        var setupOnly = suite(request("log in", Phase.SETUP));

        // when
        var selection = Selection.resolve(Selector.ALL, setupOnly, excluding("wip"), none());

        // then
        assertThat(names(selection)).containsExactly("log in");
    }

    @Test
    void resolve_keepsTheSetupOfASubSuiteWithoutMainRequestsWhenAnotherRequestIsExcluded() {
        // given
        var suite = new Suite(
                "orders",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(request("read", Phase.MAIN), request("refund", Phase.MAIN, "wip")),
                List.of(suite(request("create tenant", Phase.SETUP))));

        // when
        var selection = Selection.resolve(Selector.ALL, suite, excluding("wip"), none());

        // then
        assertThat(names(selection)).containsExactly("read", "create tenant");
    }

    @Test
    void resolve_hasAReasonInsteadOfAPlanWhenTheConfigurationLeavesNothing() {
        // when
        var bySystem = resolve(Selector.ALL.tagged("wip"), excluding("flaky,wip"), none());
        var byFile = resolve(Selector.ALL.tagged("wip"), none(), excluding("wip"));

        // then
        assertThat(bySystem.plan()).isNull();
        assertThat(bySystem.skipReason()).contains("brat.excludeTags", "flaky, wip", "a system property");
        assertThat(byFile.plan()).isNull();
        assertThat(byFile.skipReason()).contains("brat.excludeTags", "wip", "junit-platform.properties");
    }

    @Test
    void resolve_throwsForAConfiguredValueThatCannotBeATagNamingWhere() {
        // when / then
        assertThatThrownBy(() -> resolve(Selector.ALL, excluding("wip,Flaky"), none()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'Flaky'")
                .hasMessageContaining("brat.excludeTags")
                .hasMessageContaining("a system property");
        assertThatThrownBy(() -> resolve(Selector.ALL, excluding("-wip"), none()))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("starting with a letter or a digit");
        assertThatThrownBy(() -> resolve(Selector.ALL, none(), excluding("flaky wip")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("junit-platform.properties");
    }

    // --- fixtures ---

    private static Selection resolve(Selector own, Properties system, Properties file) {
        return Selection.resolve(own, SUITE, system, file);
    }

    private static List<String> names(Selection selection) {
        return selection.plan().selectedRequests().stream()
                .map(PlannedRequest::name)
                .toList();
    }

    private static Properties none() {
        return new Properties();
    }

    private static Properties excluding(String value) {
        var properties = new Properties();
        properties.setProperty("brat.excludeTags", value);
        return properties;
    }

    /** What is logged while {@code action} runs; the tests log to standard error. */
    private static String logged(Runnable action) {
        var buffer = new ByteArrayOutputStream();
        var original = System.err;
        System.setErr(new PrintStream(buffer, true, UTF_8));
        try {
            action.run();
        } finally {
            System.setErr(original);
        }
        return buffer.toString(UTF_8);
    }

    private static Suite suite(Request... requests) {
        return new Suite("orders", null, null, null, null, null, null, null, null, null, List.of(requests), null);
    }

    private static Request request(String name, Phase phase, String... tags) {
        return new Request(name, null, null, List.of(tags), null, null, null, null, phase, null, null, null, null);
    }
}
