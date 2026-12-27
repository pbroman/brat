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
import java.util.Objects;

import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * One condition func as a rule registers it: the test behind it, and the {@code args} it takes.
 * <p>
 * Declaring the keys here is what lets an argument the func does not know be rejected before the test
 * runs, so a predicate never checks for one itself.
 *
 * @param predicate the test; never {@code null}
 * @param argKeys every key the func's {@code args} may hold, in the order a message lists them, required and
 *        optional ones alike; empty for a func that takes no arguments; unmodifiable, never {@code null}
 */
public record ConditionFunc(ConditionPredicate predicate, List<String> argKeys) {

    /**
     * Validates the parts and copies the keys.
     *
     * @param predicate the test; must not be {@code null}
     * @param argKeys every key the func's {@code args} may hold; must not be {@code null} nor hold a
     *        {@code null}
     * @throws BratException if {@code predicate} or {@code argKeys} is {@code null}, or a key is
     */
    public ConditionFunc {
        nonNull(predicate, "A condition func needs a predicate");
        nonNull(argKeys, "The arg keys of a condition func must not be null");
        if (argKeys.stream().anyMatch(Objects::isNull)) {
            throw new BratException("An arg key of a condition func must not be null");
        }
        argKeys = List.copyOf(argKeys);
    }

    /**
     * Creates a func from its test and the keys of its {@code args}.
     *
     * @param predicate the test; must not be {@code null}
     * @param argKeys every key the func's {@code args} may hold, required and optional ones alike; none for a
     *        func that takes no arguments
     * @return the func
     * @throws BratException if {@code predicate} or a key is {@code null}
     */
    public static ConditionFunc of(ConditionPredicate predicate, String... argKeys) {
        nonNull(argKeys, "The arg keys of a condition func must not be null");
        // Not List.of, which rejects a null key with a NullPointerException.
        return new ConditionFunc(predicate, Arrays.asList(argKeys));
    }
}
