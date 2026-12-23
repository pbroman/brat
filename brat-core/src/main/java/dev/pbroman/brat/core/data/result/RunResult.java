/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.result;

import java.util.List;

import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.util.Require.nonNull;

/**
 * The full record of one run: what it was planned to execute, every request that executed, every suite
 * that was aborted, how long the run took, whether it was cancelled, and the failure that ended it early,
 * if one did.
 * <p>
 * <strong>A run is not necessarily a whole suite.</strong> Running a single request of a suite is a run
 * too, and {@code plan} says which requests it was to execute.
 * <p>
 * <strong>It holds results, not events.</strong> A run emits an event stream and this is not a
 * recording of it: a listener that wants every event registers for them. Keeping the two apart is
 * what stops this type growing without bound in a performance run, and a consumer that never observed
 * an event still finds everything here.
 *
 * @param plan what the run was to execute, which says whether it was the whole suite or a part of it —
 *        a run of the whole suite has a plan whose selector selects everything; never {@code null}
 * @param requestResults every request that ran, in execution order; never {@code null}, and
 *        empty when none did — the root suite was skipped, say, or the run ended before its first
 *        request. Copied and unmodifiable, so a caller holding the list it passed cannot change a
 *        finished run
 * @param suiteErrors every suite that was aborted, in the order the walk left them; never
 *        {@code null}, and empty for a run that aborted nothing. Copied and unmodifiable
 * @param elapsedMs the whole run's wall-clock duration in milliseconds, measured by the runner rather
 *        than derived from event timestamps — event delivery is serialized, so a derived figure
 *        measures delivery instead of work
 * @param cancelled whether the run was asked to stop — gracefully or at once — rather than left to
 *        finish. A cancelled run still carries the results of every request that completed before the
 *        stop, and those of the teardown requests a graceful stop ran
 * @param error what ended the run early when a structural failure did — a handler this wiring lacks,
 *        a secrets source that cannot be built — or {@code null} for a run that ended on its own or by
 *        cancellation. The run's caller receives the failure itself as an exception; this is the record
 *        of it a listener sees
 */
public record RunResult(
        RunPlan plan,
        List<RequestResult> requestResults,
        List<SuiteError> suiteErrors,
        long elapsedMs,
        boolean cancelled,
        String error) {

    /**
     * Freezes the results, matching every other data type in the model.
     *
     * @throws BratException if {@code plan}, {@code requestResults} or {@code suiteErrors} is {@code null}
     */
    public RunResult {
        nonNull(plan, "The plan must not be null");
        nonNull(requestResults, "The request results must not be null");
        nonNull(suiteErrors, "The suite errors must not be null");
        requestResults = List.copyOf(requestResults);
        suiteErrors = List.copyOf(suiteErrors);
    }

    /**
     * Whether this run failed — any request failed, any suite was aborted, the run was cancelled, or it
     * ended on a structural failure.
     * <p>
     * Derived, never stored, for the same reason {@link RequestResult#failed()} is: a verdict that
     * can disagree with the results it summarises is worse than one computed on demand.
     * <p>
     * <strong>An aborted suite counts as failure</strong> even when nothing beneath it ran, so a run
     * whose every subtree was aborted before its first request is not green.
     * <p>
     * <strong>Cancellation counts as failure.</strong> A run stopped part-way did not establish that
     * the system under test is healthy, and reporting it green is how a cancelled CI job passes.
     *
     * @return whether any request failed, any suite was aborted or the run was cancelled;
     *         {@code false} for an empty, uncancelled run with no suite errors, which failed nothing
     */
    public boolean failed() {
        return error != null
                || cancelled
                || !suiteErrors.isEmpty()
                || requestResults.stream().anyMatch(RequestResult::failed);
    }
}
