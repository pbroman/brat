/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.result;

import java.util.List;

import dev.pbroman.brat.core.api.resolver.Difference;
import dev.pbroman.brat.core.data.AssertionSeverity;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.noNullElements;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * The outcome of resolving one {@link Condition}: whether it passed, the message to report if it did
 * not, what differed, and how much that failure matters.
 * <p>
 * {@code toString} masks the condition's secrets and shows no value of a difference, so it is safe to log.
 *
 * @param condition the resolved condition, interpolated where interpolation succeeded
 * @param message the message to report on failure, or {@code null}
 * @param passed whether the condition resolved to {@code true}
 * @param severity the severity declared on the assertion this came from; never {@code null} on a
 *        constructed result, defaulting to {@link AssertionSeverity#FAIL} when none was given
 * @param differences what differed, beside the author's {@code message}, in the order found; empty for a
 *        condition that passed, was negated, could not be resolved, or whose func does not say. Unmodifiable,
 *        never {@code null}. <strong>They arrive here unmasked, secrets included.</strong> A reporter has to mask
 *        them before they leave the run, whether to a console, a file or another system; {@link Difference}
 *        says how
 */
public record AssertionResult(
        Condition condition, String message, boolean passed, AssertionSeverity severity, List<Difference> differences) {

    /**
     * Validates the condition, defaults a {@code null} severity to {@link AssertionSeverity#FAIL} and copies the
     * differences, {@code null} standing for none.
     *
     * @throws BratException if {@code condition} is {@code null}, or if {@code differences} holds a {@code null}
     */
    public AssertionResult {
        nonNull(condition, "The condition cannot be null");
        if (severity == null) {
            severity = AssertionSeverity.FAIL;
        }
        differences = differences == null ? List.of() : differences;
        noNullElements(differences, "A difference must not be null");
        differences = List.copyOf(differences);
    }

    /**
     * A result without differences.
     *
     * @param condition the resolved condition; must not be {@code null}
     * @param message the message to report on failure, or {@code null}
     * @param passed whether the condition resolved to {@code true}
     * @param severity the severity declared on the assertion, or {@code null} for
     *        {@link AssertionSeverity#FAIL}
     * @throws BratException if {@code condition} is {@code null}
     */
    public AssertionResult(Condition condition, String message, boolean passed, AssertionSeverity severity) {
        this(condition, message, passed, severity, List.of());
    }
}
