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
import dev.pbroman.brat.core.data.ChainedCondition;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.data.Condition.OUTCOME_B;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.checkNotInterpolated;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateArgs;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateDisplayText;
import static dev.pbroman.brat.core.interpolation.configdata.InterpolatorUtils.interpolateStructure;

/**
 * Interpolates every field of a {@link ChainedCondition}.
 */
public final class ChainedConditionInterpolator implements ConfigDataInterpolator<ChainedCondition> {

    /**
     * Interpolates the link's {@code b}, {@code args} and {@code message}.
     * <p>
     * {@code func} is a name, not a value, and is copied through uninterpolated — the same treatment
     * {@code ConditionInterpolator} gives it. The link's {@code a} is not its own: it belongs to the
     * parent assertion and is interpolated exactly once there.
     * <p>
     * The copy's {@code message} never holds a secret: if a token in it resolved to one, the copy keeps
     * the authored text, {@code ${…}} expressions and all.
     * <p>
     * Outcome keys are {@code b}, {@code args.<name>} and {@code message}, chosen so they compose
     * without collision with the {@code a} outcome the parent contributes when a resolver builds this
     * link's full condition. A {@code b} that is a mapping or a sequence has no key of its own: only the values
     * in it that interpolation changed are recorded, by path ({@code b.name}, {@code b[0]}), so one made of
     * literals records nothing.
     *
     * @param target the chained condition to interpolate
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @return a new chained condition with {@code b}, every {@code args} value and {@code message}
     *         interpolated, carrying the outcomes above in that order. A
     *         {@code null} {@code b} or {@code message} yields no outcome for that field and stays
     *         {@code null} on the copy
     * @throws BratException if {@code target} is already an
     *         interpolated copy, or if an {@code args} entry has a {@code null} value
     */
    @Override
    public ChainedCondition interpolated(
            ChainedCondition target, Interpolation interpolation, RuntimeData runtimeData) {
        checkNotInterpolated(target);

        var outcomes = new LinkedHashMap<String, InterpolationOutcome>();
        var bValue = interpolateStructure(interpolation, runtimeData, outcomes, OUTCOME_B, target.getB());
        var argsValues = interpolateArgs(target.getArgs(), interpolation, runtimeData, outcomes);
        var messageValue = interpolateDisplayText(interpolation, runtimeData, outcomes, "message", target.getMessage());

        return new ChainedCondition(target.getFunc(), bValue, messageValue, argsValues, outcomes);
    }
}
