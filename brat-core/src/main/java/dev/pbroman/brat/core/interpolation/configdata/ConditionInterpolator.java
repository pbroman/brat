/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.configdata;

import java.util.LinkedHashMap;

import dev.pbroman.brat.core.api.interpolation.ConfigDataInterpolator;
import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.interpolation.InterpolationOutcome;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.data.Condition.OUTCOME_A;
import static dev.pbroman.brat.core.data.Condition.OUTCOME_B;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.checkNotInterpolated;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateArgs;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateStructure;

/**
 * Interpolates every field of a {@link Condition}.
 */
public final class ConditionInterpolator implements ConfigDataInterpolator<Condition> {

    /**
     * Interpolates the condition's {@code a}, {@code b} and {@code args}.
     * <p>
     * {@code func} is a name, not a value, and is copied through uninterpolated.
     * <p>
     * Outcome keys are {@code a}, {@code b} and {@code args.<name>}, in that order. An operand that is a mapping
     * or a sequence has no key of its own: only the values in it that interpolation changed are recorded, by
     * path ({@code b.name}, {@code b[0]}), so one made of literals records nothing.
     *
     * @param target the condition to interpolate
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @return a new condition with {@code a}, {@code b} and every {@code args} value interpolated,
     *         carrying the outcomes above. A {@code null} {@code a} or {@code b} yields no outcome for
     *         that field and stays {@code null} on the copy; an empty {@code args} yields no
     *         {@code args.*} outcomes
     * @throws BratException if {@code target} is already an
     *         interpolated copy, or if an {@code args} entry has a {@code null} value
     */
    @Override
    public Condition interpolated(Condition target, Interpolation interpolation, RuntimeData runtimeData) {
        checkNotInterpolated(target);

        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        var aValue = interpolateStructure(interpolation, runtimeData, outcomes, OUTCOME_A, target.getA());
        var bValue = interpolateStructure(interpolation, runtimeData, outcomes, OUTCOME_B, target.getB());
        var argsValues = interpolateArgs(target.getArgs(), interpolation, runtimeData, outcomes);

        return new Condition(target.getFunc(), aValue, bValue, argsValues, outcomes);
    }
}
