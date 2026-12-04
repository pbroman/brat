/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.result;

import dev.pbroman.brat.core.data.Phase;

/**
 * Where one request execution sits: four coordinates the author wrote, and one the run assigned.
 * <p>
 * Carried both by a {@link RequestResult} and — before any result exists — by the events that fire
 * when a request starts and when an attempt finishes. Those two consumers are why it is a type rather
 * than five fields repeated in three places.
 * <p>
 * It describes a <em>request</em> and must not be generalised to suites: a suite has no {@code id}.
 *
 * @param path the address, built from the names from the root down and joined with {@code /}. What a
 *        report prints, an event carries, and {@code --select} matches. Computed, never authored
 * @param id the author's optional correlation key, or {@code null}. Survives a rename, which the
 *        path does not — baselines and trend history key on it and fall back to the path without one
 * @param name this node's own name, the last segment of the path
 * @param phase when the request runs within its declaring suite: {@link Phase#MAIN} unless the
 *        author marked it setup or teardown
 * @param requestNo this execution's sequence number within the run
 */
public record RequestCoordinates(String path, String id, String name, Phase phase, int requestNo) {}
