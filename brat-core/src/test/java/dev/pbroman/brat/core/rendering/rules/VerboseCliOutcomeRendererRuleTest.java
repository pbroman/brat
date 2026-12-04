/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.rendering.rules;

import java.util.LinkedHashMap;
import java.util.Map;

import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.api.rendering.RenderTarget;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VerboseCliOutcomeRendererRuleTest {

    VerboseCliOutcomeRendererRule underTest = new VerboseCliOutcomeRendererRule();

    @Test
    void render_returnsNullForOtherKinds() {
        assertThat(underTest.render("console", new RenderTarget(Map.of()))).isEmpty();
    }

    @Test
    void render_groupsByKeyPrefix() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        outcomes.put("url", new InterpolationOutcome("resolved", "${x} → resolved"));
        outcomes.put(
                "header.Authorization", new InterpolationOutcome("Bearer ***", "Bearer ${secrets.token} → Bearer ***"));
        outcomes.put("auth.type", new InterpolationOutcome("none", "none"));

        // when
        var result = underTest.render("verbose-cli", new RenderTarget(outcomes)).orElseThrow();

        // then
        assertThat(result)
                .contains("url: ${x} → resolved")
                .contains("Header:")
                .contains("  Authorization: Bearer ${secrets.token} → Bearer ***")
                .contains("Auth:")
                .contains("  type: none");
    }

    @Test
    void render_headsTheSectionsWithTheLabelWhenThereIsOne() {
        // given
        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        outcomes.put("url", new InterpolationOutcome("resolved", "resolved"));

        // when
        var result = underTest
                .render("verbose-cli", new RenderTarget("HttpRequestDefinition", outcomes))
                .orElseThrow();

        // then
        assertThat(result).startsWith("HttpRequestDefinition:" + System.lineSeparator());
    }

    @Test
    void render_isTheLabelAloneWhenThereAreNoOutcomes() {
        // when
        var result = underTest
                .render("verbose-cli", new RenderTarget("Auth", Map.of()))
                .orElseThrow();

        // then
        assertThat(result).isEqualTo("Auth:");
    }
}
