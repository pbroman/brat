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
 * One condition func as a rule registers it: the test behind it, and the {@code args} it takes.
 * <p>
 * Create one with {@link #of} from a test that answers yes or no, or with {@link #explaining} from one that
 * also says what differed.
 * <p>
 * Declaring the keys here is what lets an argument the func does not know be rejected before the test
 * runs, so a test never checks for one itself.
 *
 * @param check the test; never {@code null}
 * @param argKeys every key the func's {@code args} may hold, in the order a message lists them, required and
 *        optional ones alike; empty for a func that takes no arguments; unmodifiable, never {@code null}
 */
public record ConditionFunc(ConditionCheck check, List<String> argKeys) {

    /**
     * Validates the parts and copies the keys.
     *
     * @param check the test; must not be {@code null}
     * @param argKeys every key the func's {@code args} may hold; must not be {@code null} nor hold a
     *        {@code null}
     * @throws BratException if {@code check} or {@code argKeys} is {@code null}, or a key is
     */
    public ConditionFunc {
        nonNull(check, "A condition func needs a check");
        noNullElements(argKeys, "The arg keys of a condition func, and each of them, must not be null");
        argKeys = List.copyOf(argKeys);
    }

    /**
     * Creates a func from a test that answers yes or no, and the keys of its {@code args}.
     *
     * @param predicate the test; must not be {@code null}
     * @param argKeys every key the func's {@code args} may hold, required and optional ones alike; none for a
     *        func that takes no arguments
     * @return the func
     * @throws BratException if {@code predicate} or a key is {@code null}
     */
    public static ConditionFunc of(ConditionPredicate predicate, String... argKeys) {
        nonNull(predicate, "A condition func needs a predicate");
        return explaining((a, b, args) -> ConditionResult.of(predicate.test(a, b, args)), argKeys);
    }

    /**
     * Creates a func from a test that says what differed, and the keys of its {@code args}.
     *
     * @param check the test; must not be {@code null}
     * @param argKeys every key the func's {@code args} may hold, required and optional ones alike; none for a
     *        func that takes no arguments
     * @return the func
     * @throws BratException if {@code check} or a key is {@code null}
     */
    public static ConditionFunc explaining(ConditionCheck check, String... argKeys) {
        nonNull(argKeys, "The arg keys of a condition func must not be null");
        // Not List.of, which rejects a null key with a NullPointerException.
        return new ConditionFunc(check, Arrays.asList(argKeys));
    }
}
