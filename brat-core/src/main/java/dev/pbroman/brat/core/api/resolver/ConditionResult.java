/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.Arrays;
import java.util.List;

import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.noNullElements;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * The verdict on one condition: whether it holds and, if it does not, what differed where that is known.
 *
 * @param passed whether the condition holds
 * @param differences what differed, in the order found; unmodifiable, never {@code null}. Always empty when
 *        the condition holds. Empty for one that does not hold means only that there is nothing more to say
 *        than that
 */
public record ConditionResult(boolean passed, List<Difference> differences) {

    /**
     * Validates the parts and copies the differences.
     *
     * @param passed whether the condition holds
     * @param differences what differed; must not be {@code null} nor hold a {@code null}, and must be empty
     *        if {@code passed}
     * @throws BratException if {@code differences} is {@code null} or holds a {@code null}, or if it is not
     *         empty although {@code passed}
     */
    public ConditionResult {
        noNullElements(differences, "The differences of a condition result, and each of them, must not be null");
        if (passed && !differences.isEmpty()) {
            throw new BratException("A condition that holds has no differences");
        }
        differences = List.copyOf(differences);
    }

    /**
     * A verdict with nothing more to say.
     *
     * @param passed whether the condition holds
     * @return the result, without differences
     */
    public static ConditionResult of(boolean passed) {
        return new ConditionResult(passed, List.of());
    }

    /**
     * The verdict that the condition holds.
     *
     * @return the result
     */
    public static ConditionResult holds() {
        return of(true);
    }

    /**
     * The verdict that the condition does not hold, saying what differed.
     *
     * @param differences what differed, in the order to report it; at least one, none {@code null}
     * @return the result
     * @throws BratException if {@code differences} is {@code null}, empty or holds a {@code null}
     */
    public static ConditionResult differs(Difference... differences) {
        nonNull(differences, "The differences of a condition result must not be null");
        if (differences.length == 0) {
            throw new BratException("A condition that differs needs at least one difference");
        }
        return new ConditionResult(false, Arrays.asList(differences));
    }

    /**
     * The verdict on the negated condition.
     *
     * @return the opposite verdict, always without differences: a condition that fails because its opposite
     *         holds differs nowhere in particular
     */
    public ConditionResult negated() {
        return of(!passed);
    }
}
