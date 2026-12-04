/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.result;

import java.util.Map;
import java.util.Optional;

import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.data.AssertionSeverity;
import dev.pbroman.brat.core.data.ConfigData;
import dev.pbroman.brat.core.data.RequestOptions;

/**
 * The full record of one request execution: where it sat, what was sent, how it ended, what it cost,
 * and what its response actions produced.
 *
 * @param coordinates which request this was, and where in the run
 * @param requestDefinition what was sent — the request as the last attempt sent it, credentials
 *        included; the interpolated copy where no attempt got as far as sending, or where the last one
 *        failed before it did; and the authored one where interpolation is what failed. Ask
 *        {@link ConfigData#isInterpolated()} whether it was interpolated;
 *        the type answers the question itself rather than carrying a second field for it
 * @param requestOptions what the run resolved for the request, on the same terms: the interpolated
 *        copy where interpolation reached and passed it, the authored one otherwise. Never {@code null}
 *        on a result the request processor produced; a directly constructed instance may hold
 *        {@code null}, which this type does not substitute for
 * @param status how the protocol call ended. <strong>Not the verdict</strong> — see {@link #failed()}
 * @param elapsedMs wall clock from the request starting to it finishing, in milliseconds: every
 *        attempt, the waits between them, interpolation and assertion evaluation. Excludes
 *        {@code waitAfter}, which is the suite's pacing rather than this request's cost. What a test
 *        report shows, and for a polled request it is dominated by the waits between attempts rather
 *        than by any single round trip
 * @param waitAfterMs the pause the walk takes after this request, in milliseconds — its resolved
 *        {@code waitAfter}. {@code 0} where none was declared, and {@code 0} whenever the request
 *        stopped before its flow control was resolved: a skipped request, or one whose definition,
 *        options or flow control failed. Not part of {@code elapsedMs}
 * @param responseActionsResult what the assertions and captures produced; never {@code null}, and
 *        {@link ResponseActionsResult#NONE} for a request whose response actions never ran
 */
public record RequestResult(
        RequestCoordinates coordinates,
        RequestDefinition requestDefinition,
        RequestOptions requestOptions,
        RequestStatus status,
        long elapsedMs,
        long waitAfterMs,
        ResponseActionsResult responseActionsResult) {

    /**
     * Defaults {@code responseActionsResult} to {@link ResponseActionsResult#NONE}.
     */
    public RequestResult {
        responseActionsResult = responseActionsResult == null ? ResponseActionsResult.NONE : responseActionsResult;
    }

    /**
     * Whether this request failed — the verdict, which no single field carries.
     * <p>
     * Derived rather than stored because three unrelated things fail a request and the status is only
     * one of them. It is {@code true} when any of these holds:
     * <ul>
     *   <li>the status is {@link RequestStatus.Errored} — it could not be performed at all;</li>
     *   <li>the status is {@link RequestStatus.GaveUp} — it polled and its condition never held;</li>
     *   <li>any assertion result did not pass <em>and</em> carries
     *       {@link AssertionSeverity#FAIL} — a failed {@code WARN} assertion is recorded and does not
     *       fail the request;</li>
     *   <li>any capture failed — a capture has no severity, so any failure counts.</li>
     * </ul>
     * A {@link RequestStatus.Skipped} request has not failed: it did not run.
     *
     * @return whether this request counts as failed
     */
    public boolean failed() {
        boolean assertionFailed = responseActionsResult().assertionResults().stream()
                .anyMatch(result -> !result.passed() && AssertionSeverity.FAIL.equals(result.severity()));
        return status instanceof RequestStatus.Errored
                || status instanceof RequestStatus.GaveUp
                || !responseActionsResult().captureFailures().isEmpty()
                || assertionFailed;
    }

    /**
     * The response this request received, in the namespace form its handler flattened it into — the
     * same view {@code ${response.*}} reads.
     * <p>
     * For a {@link RequestStatus.Completed} request it is that status's {@code responseVars}; for a
     * {@link RequestStatus.GaveUp} poll, its last attempt's, which always received one. An
     * {@link RequestStatus.Errored} or {@link RequestStatus.Skipped} request carries none: every way a
     * request errors happens before or instead of a response.
     *
     * @return the response, or {@link Optional#empty()} for an errored or skipped request; never
     *         {@code null}
     */
    public Optional<Map<String, Object>> responseVars() {
        if (status instanceof RequestStatus.Completed completed) {
            return Optional.of(completed.responseVars());
        }
        if (status instanceof RequestStatus.GaveUp gaveUp) {
            return Optional.of(gaveUp.lastAttempt().responseVars());
        }
        return Optional.empty();
    }
}
