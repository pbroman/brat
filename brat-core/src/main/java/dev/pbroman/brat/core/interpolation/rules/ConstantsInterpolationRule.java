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
import lombok.extern.slf4j.Slf4j;

import static dev.pbroman.brat.core.interpolation.InterpolationChecks.requireNamespaces;
import static dev.pbroman.brat.core.util.Constants.CONSTANTS;

/**
 * An {@link InterpolationRule} for constants.
 */
@Slf4j
public final class ConstantsInterpolationRule extends AbstractInterpolationRule {

    /**
     * Constructs an {@link InterpolationRule} for constants.
     *
     */
    public ConstantsInterpolationRule() {
        super(CONSTANTS);
    }

    @Override
    protected String resolve(String input, RuntimeData runtimeData) {
        requireNamespaces(runtimeData, CONSTANTS);
        return simpleInterpolation(input, runtimeData, runtimeData.getConstants());
    }

    /**
     * {@inheritDoc}
     *
     * @throws BratException on missing replacement for a constant.
     */
    @Override
    protected String onMissingReplacement(String placeholder, String input, RuntimeData runtimeData) {
        throw new BratException("The constant '" + placeholder + "' is not set.");
    }
}
