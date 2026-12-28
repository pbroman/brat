/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.Map;

import dev.pbroman.brat.core.exception.BratException;

/**
 * The test behind a condition func that can say what differed. A func that only answers yes or no is a
 * {@link ConditionPredicate}.
 */
@FunctionalInterface
public interface ConditionCheck {

    /**
     * Checks the condition's operands.
     * <p>
     * Negation is not this method's concern: it answers the func as named, and a negated condition gets the
     * opposite verdict without the differences.
     *
     * @param a the first operand, already interpolated; {@code null} only for a func whose rule asks it about
     *        one
     * @param b the second operand, already interpolated, or {@code null} for a unary func
     * @param args the func's arguments, already interpolated, holding only keys its {@link ConditionFunc}
     *        declares; never {@code null}, empty when the author declared none
     * @return the verdict, with the paths of its differences starting at {@code a}; must not be {@code null}
     * @throws BratException if an argument this func requires is missing or unusable
     */
    ConditionResult check(Object a, Object b, Map<String, String> args);
}
