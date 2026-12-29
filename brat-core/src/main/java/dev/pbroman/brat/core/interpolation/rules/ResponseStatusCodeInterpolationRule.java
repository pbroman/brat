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
import static dev.pbroman.brat.core.util.Constants.RESPONSE_STATUS_CODE;
import static dev.pbroman.brat.core.util.Constants.RESPONSE_VARS;
import static dev.pbroman.brat.core.util.Constants.STATUS_CODE;
import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * An {@link InterpolationRule} resolving {@code ${response.statusCode}} to the previous response's
 * status code, which for an HTTP response is a number.
 */
public final class ResponseStatusCodeInterpolationRule extends AbstractInterpolationRule {

    /**
     * Constructs an {@link InterpolationRule} for status codes.
     */
    public ResponseStatusCodeInterpolationRule() {
        super(RESPONSE_STATUS_CODE);
    }

    /**
     * {@code ${response.statusCode}} carries no key, so the whole token is the namespace.
     *
     * @param input the token to test; never {@code null}
     * @return whether {@code input} is {@code ${response.statusCode}}
     */
    @Override
    protected boolean claims(String input) {
        return claimsExactToken(input);
    }

    /**
     * Resolves the token to the status code as the response holds it, its type kept: the number {@code 200} for
     * an HTTP response, not the text {@code "200"}.
     *
     * @param input the token; not used, since it carries no key
     * @param runtimeData the object containing values
     * @return the status code; never {@code null}
     * @throws BratException if {@code runtimeData} is {@code null}
     *         or holds no {@code responseVars}, or if the response has no status code
     */
    @Override
    protected Object resolve(String input, RuntimeData runtimeData) {
        requireNamespaces(runtimeData, RESPONSE_VARS);
        var statusCode = runtimeData.getResponseVars().get(STATUS_CODE);
        nonNull(statusCode, "The response status code is not present.");
        return statusCode;
    }
}
