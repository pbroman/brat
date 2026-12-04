/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.interpolation.rules;

import dev.pbroman.brat.core.api.interpolation.InterpolationRule;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.interpolation.InterpolationChecks.requireNamespaces;
import static dev.pbroman.brat.core.util.Constants.PARAMS;

/**
 * An {@link InterpolationRule} for execution-time parameters — values injected at suite launch
 * (e.g. via a CLI flag) rather than defined in the test suite itself, for flow-control and
 * performance concerns (thread counts, load profiles, skipping assertions) that shouldn't live
 * in {@code env} or {@code constants}.
 */
public final class ParamsInterpolationRule extends AbstractInterpolationRule {

    /**
     * Constructs an {@link InterpolationRule} for execution-time parameters.
     *
     */
    public ParamsInterpolationRule() {
        super(PARAMS);
    }

    @Override
    protected String resolve(String input, RuntimeData runtimeData) {
        requireNamespaces(runtimeData, PARAMS);
        return simpleInterpolation(input, runtimeData, runtimeData.getParams());
    }

    /**
     * {@inheritDoc}
     *
     * @throws BratException on missing replacement for a parameter with no fallback declared.
     */
    @Override
    protected String onMissingReplacement(String placeholder, String input, RuntimeData runtimeData) {
        throw new BratException("The parameter '" + placeholder + "' is not set.");
    }
}
