/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import java.util.Map;

import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestOptionsTest {

    @Test
    void timeoutMs_isTheDeclaredValue() {
        // given
        var options = new RequestOptions("5000");

        // when
        var millis = options.timeoutMs();

        // then
        assertThat(millis).isEqualTo(5000L);
    }

    @Test
    void timeoutMs_defaultsWhenNoTimeoutWasDeclared() {
        // when
        var millis = new RequestOptions(null).timeoutMs();

        // then
        assertThat(millis).isEqualTo(30000L);
    }

    @Test
    void timeoutMs_defaultsWhenTheTimeoutIsBlank() {
        // when
        var millis = new RequestOptions("   ").timeoutMs();

        // then
        assertThat(millis).isEqualTo(30000L);
    }

    @Test
    void timeoutMs_defaultsWhenTheTimeoutAsksForTheDefaultInAnyCase() {
        for (var spelling : new String[] {"default", "Default", "DEFAULT", " default "}) {
            // when
            var millis = new RequestOptions(spelling).timeoutMs();

            // then
            assertThat(millis).as("timeout '%s'", spelling).isEqualTo(30000L);
        }
    }

    @Test
    void timeoutMs_rejectsAWordThatIsNotDefault() {
        // given
        var options = new RequestOptions("defaults");

        // when / then
        assertThatThrownBy(options::timeoutMs).isInstanceOf(BratException.class).hasMessageContaining("defaults");
    }

    @Test
    void timeoutMs_toleratesSurroundingWhitespace() {
        // when
        var millis = new RequestOptions(" 750 ").timeoutMs();

        // then
        assertThat(millis).isEqualTo(750L);
    }

    @Test
    void timeoutMs_throwsIfNotAWholeNumber() {
        // given
        var options = new RequestOptions("soon");

        // when / then
        assertThatThrownBy(options::timeoutMs).isInstanceOf(BratException.class).hasMessageContaining("soon");
    }

    @Test
    void timeoutMs_throwsIfZero() {
        // given
        var options = new RequestOptions("0");

        // when / then
        assertThatThrownBy(options::timeoutMs).isInstanceOf(BratException.class).hasMessageContaining("0");
    }

    @Test
    void timeoutMs_throwsIfNegative() {
        // given
        var options = new RequestOptions("-1");

        // when / then
        assertThatThrownBy(options::timeoutMs).isInstanceOf(BratException.class).hasMessageContaining("-1");
    }

    @Test
    void timeoutMs_throwsOnAnUninterpolatedToken() {
        // given — the value a walk assembles before the interpolator has run
        var options = new RequestOptions("${vars.timeout}");

        // when / then
        assertThatThrownBy(options::timeoutMs)
                .isInstanceOf(BratException.class)
                .hasMessageContaining("${vars.timeout}");
    }

    @Test
    void isInterpolated_isFalseForAnAssembledInstance() {
        // when
        var options = new RequestOptions("5000");

        // then
        assertThat(options.isInterpolated()).isFalse();
        assertThat(options.getOutcomes()).isNull();
    }

    @Test
    void isInterpolated_isTrueForACopyCarryingOutcomes() {
        // given
        var outcomes = Map.of("timeout", new InterpolationOutcome("5000", "${vars.t} -> 5000"));

        // when
        var options = new RequestOptions("5000", null, outcomes);

        // then
        assertThat(options.isInterpolated()).isTrue();
        assertThat(options.getOutcomes()).containsOnlyKeys("timeout");
    }

    // --- followRedirects ---

    @Test
    void followRedirects_isFalseWhenNothingWasDeclaredOrItIsBlank() {
        // when / then
        assertThat(new RequestOptions(null).followRedirects()).isFalse();
        assertThat(new RequestOptions(null, "  ", null, null).followRedirects()).isFalse();
    }

    @Test
    void followRedirects_readsTrueAndFalseInAnyCaseIgnoringWhitespace() {
        // when / then
        assertThat(new RequestOptions(null, "true", null, null).followRedirects())
                .isTrue();
        assertThat(new RequestOptions(null, " TRUE ", null, null).followRedirects())
                .isTrue();
        assertThat(new RequestOptions(null, "False", null, null).followRedirects())
                .isFalse();
    }

    @Test
    void followRedirects_throwsForAnythingElseQuotingIt() {
        // when / then
        assertThatThrownBy(() -> new RequestOptions(null, "yes", null, null).followRedirects())
                .isInstanceOf(BratException.class)
                .hasMessageContaining("'yes'");
        assertThatThrownBy(() -> new RequestOptions(null, "${env.follow}", null, null).followRedirects())
                .isInstanceOf(BratException.class)
                .hasMessageContaining("${env.follow}");
    }

    @Test
    void constructor_defaultsFollowRedirectsToNullInTheShorterForms() {
        // when / then
        assertThat(new RequestOptions("1000").getFollowRedirects()).isNull();
        assertThat(new RequestOptions("1000", null, (Map<String, InterpolationOutcome>) null).getFollowRedirects())
                .isNull();
    }
}
