/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.configdata;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionInterpolatorTest {

    private final ConditionInterpolator underTest = new ConditionInterpolator();
    private final Interpolation interpolation = Mockito.mock(Interpolation.class);
    private final RuntimeData runtimeData = Mockito.mock(RuntimeData.class);

    @BeforeEach
    void setUp() {
        Mockito.when(interpolation.outcome(Mockito.any(), Mockito.any())).thenAnswer(call -> {
            // A token resolves to "resolved"; plain text to itself, reported as itself.
            String input = call.getArgument(0);
            return input != null && input.contains("${")
                    ? new InterpolationOutcome("resolved", input + " → resolved")
                    : new InterpolationOutcome(input, String.valueOf(input));
        });
    }

    @Test
    void interpolated_carriesTheArgsOntoTheCopy() {
        // given
        var condition = new Condition("isCloseTo", "0.51", "0.5", Map.of("offset", "0.01"));

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat(result.getArgs()).containsExactly(Map.entry("offset", "0.01"));
    }

    @Test
    void interpolated_keysArgOutcomesByDottedPath() {
        // given
        var condition = new Condition("isCloseTo", "0.51", "0.5", Map.of("offset", "0.01"));

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then — `args.offset`, never `params.offset`, which would collide with the ${params.x} namespace
        assertThat(result.getOutcomes()).containsKey("args.offset");
    }

    @Test
    void interpolated_defaultsAbsentArgsToAnEmptyMap() {
        // when
        var result = underTest.interpolated(new Condition("isNull", "a"), interpolation, runtimeData);

        // then
        assertThat(result.getArgs()).isEmpty();
    }

    @Test
    void interpolated_throwsForAnArgumentDeclaredWithoutAValue() {
        // given — `args: { offset: }` in YAML binds a null value
        var args = new HashMap<String, String>();
        args.put("offset", null);
        var condition = new Condition("isCloseTo", "0.51", "0.5", args);

        // when / then
        assertThatThrownBy(() -> underTest.interpolated(condition, interpolation, runtimeData))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("offset");
    }

    // --- structured operands (D3: interpolate scalar leaves only, keys by dotted path) ---

    @Test
    @SuppressWarnings("unchecked")
    void interpolated_keepsAStructuredOperandAStructure() {
        // given
        var condition = new Condition("isEqualTo", "${response.json.$}", Map.of("name", "John"));

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then — not flattened to the text "{name=John}"
        assertThat(result.getB()).isInstanceOf(Map.class);
        assertThat((Map<Object, Object>) result.getB()).containsEntry("name", "John");
    }

    @Test
    @SuppressWarnings("unchecked")
    void interpolated_interpolatesTheScalarLeavesOfAStructuredOperand() {
        // given
        var condition = new Condition("isEqualTo", "a", Map.of("name", "${vars.name}"));

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat((Map<Object, Object>) result.getB()).containsEntry("name", "resolved");
        assertThat(result.getOutcomes()).containsKey("b.name");
    }

    @Test
    void interpolated_keysNestedAndIndexedLeavesByPath() {
        // given
        var nested = Map.of("address", Map.of("street", "${vars.street}"));
        var condition = new Condition("isEqualTo", List.of("${vars.first}", "${vars.second}"), nested);

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat(result.getOutcomes()).containsKeys("a[0]", "a[1]", "b.address.street");
    }

    @Test
    @SuppressWarnings("unchecked")
    void interpolated_preservesSequenceOrderAndNesting() {
        // given
        var condition = new Condition("isEqualTo", List.of("one", "two", "three"), null);

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat((List<Object>) result.getA()).containsExactly("one", "two", "three");
    }

    @Test
    void interpolated_keepsTheTypesOfAuthoredLiterals() {
        // given
        var condition = new Condition("isEqualTo", 42, Map.of("age", 30, "active", true));

        // when
        var result = underTest.interpolated(condition, interpolation, runtimeData);

        // then
        assertThat(result.getA()).isEqualTo(42);
        assertThat(result.getB()).isEqualTo(Map.of("age", 30, "active", true));
    }
}
