/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.interpolation;

import dev.pbroman.brat.core.data.ConfigData;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;

/**
 * Interpolates every field of one concrete {@link ConfigData} type.
 *
 * @param <T> the concrete {@link ConfigData} type this implementation interpolates
 */
public interface ConfigDataInterpolator<T extends ConfigData> {

    /**
     * Interpolates every field of {@code target} and returns a new instance.
     *
     * @param target the object to interpolate
     * @param interpolation the interpolation implementation
     * @param runtimeData the runtime data
     * @return a new instance with every field interpolated; {@link ConfigData#getOutcomes()} on
     *         the result holds every field's {@link InterpolationOutcome}, keyed by field name,
     *         in field-declaration order
     * @throws BratException if {@code target} is {@code null}, or is already an interpolated copy.
     *         An implementation may throw for more than this — a required nested value that is
     *         absent, or a field that fails to interpolate — and states those conditions itself
     */
    T interpolated(T target, Interpolation interpolation, RuntimeData runtimeData);
}
