/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import dev.pbroman.brat.core.api.listener.RunControl;
import dev.pbroman.brat.core.api.listener.RunEvent;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.RequestOptions;
import dev.pbroman.brat.core.data.Suite;
import dev.pbroman.brat.core.data.plan.RunPlan;
import dev.pbroman.brat.core.data.result.RequestCoordinates;
import dev.pbroman.brat.core.data.result.RequestResult;
import dev.pbroman.brat.core.data.result.SuiteError;
import dev.pbroman.brat.core.data.result.SuiteStatus;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;

import static dev.pbroman.brat.core.data.Phase.MAIN;
import static dev.pbroman.brat.core.data.Phase.SETUP;
import static dev.pbroman.brat.core.data.Phase.TEARDOWN;

/**
 * Walks a suite tree as a {@link RunPlan} selects from it: visits every suite and request in the decided
 * order, runs each selected request through the {@link RequestProcessor}, and reports each node as it is
 * entered and left.
 * <p>
 * Constructed once per run, over that run's collaborators. It owns order and the event pairs;
 * {@link RequestProcessor} owns everything that happens to one request, and learns nothing about the
 * tree.
 * <p>
 * <strong>Results and errors are handed on as they are produced</strong> — one result per request that
 * ran, one error per suite that was aborted — to the consumers given at construction. The walk keeps
 * no list of its own and never reads back anything it handed on: whatever it reports about a suite
 * comes from what it observed while walking that suite.
 */
final class SuiteRunner {

    /** Why a var an unselected request captures has no value. */
    private static final String NOT_SELECTED = "That request is not selected";

    private final RequestProcessor processor;
    private final ProtocolRegistry protocolRegistry;
    private final SuiteEntryEvaluator entryEvaluator;
    private final Consumer<RunEvent> eventConsumer;
    private final Consumer<RequestResult> resultConsumer;
    private final Consumer<SuiteError> errorConsumer;
    private final RunControl runControl;
    private final Predicate<Phase> stopRequested;

    /**
     * What stays the same through one walk.
     *
     * @param nodes what the plan runs
     * @param runtimeData the run's namespaces
     * @param requestNo the walk's request counter, advanced once per request started
     */
    private record Walk(SelectedNodes nodes, RuntimeData runtimeData, AtomicInteger requestNo) {}

    /**
     * Constructs a runner for one run.
     *
     * @param processor runs one request and returns its result
     * @param protocolRegistry selects the handler that performs a request
     * @param entryEvaluator evaluates each suite's {@code setVars} and {@code skipCondition} on entry
     * @param eventConsumer receives every suite and request event, in the order they happen
     * @param resultConsumer receives one result per request that ran, in execution order
     * @param errorConsumer receives one error per suite that was aborted, in the order they are left
     * @param runControl the stopping channel, checked before every node and during every pause
     */
    SuiteRunner(
            RequestProcessor processor,
            ProtocolRegistry protocolRegistry,
            SuiteEntryEvaluator entryEvaluator,
            Consumer<RunEvent> eventConsumer,
            Consumer<RequestResult> resultConsumer,
            Consumer<SuiteError> errorConsumer,
            RunControl runControl) {
        this.processor = processor;
        this.protocolRegistry = protocolRegistry;
        this.entryEvaluator = entryEvaluator;
        this.eventConsumer = eventConsumer;
        this.resultConsumer = resultConsumer;
        this.errorConsumer = errorConsumer;
        this.runControl = runControl;
        this.stopRequested = stopRequested(runControl);
    }

    /**
     * The rule deciding whether the work of a phase stops now: a teardown request is stopped by a cancel
     * alone, any other work by a stop or a cancel.
     *
     * @param runControl the run's control, consulted on every call of the result; must not be
     *        {@code null}
     * @return whether work of the given phase should stop, given the run's state at the moment it is
     *         asked
     */
    static Predicate<Phase> stopRequested(RunControl runControl) {
        return phase -> phase == TEARDOWN ? runControl.isCancelled() : runControl.isStopping();
    }

    /**
     * Walks the plan's suite and everything beneath it, running the requests the plan selects.
     * What happens to the rest comes last, under <em>What a plan leaves out</em>.
     * <p>
     * <strong>At every suite</strong>, {@code SuiteEntered} is emitted first and {@code runtimeData}'s
     * current path set to the suite's path. Then its entry is evaluated — its {@code setVars}, then its
     * {@code skipCondition} (see {@link SuiteEntryEvaluator#enter}) — and, unless that skips or aborts
     * it, what it contains runs in four steps, then {@code SuiteExited}:
     * <ol>
     *   <li>its {@code phase: setup} requests;</li>
     *   <li>its other requests;</li>
     *   <li>its subSuites, each walked the same way;</li>
     *   <li>its {@code phase: teardown} requests.</li>
     * </ol>
     * Each step keeps declaration order. Only requests carry a phase; a subSuite runs in step 3.
     * <p>
     * <strong>A suite that does not run.</strong> If its entry says <em>skip</em>, it exits
     * {@code Skipped} with nothing beneath it walked. If its entry says <em>abort</em>, it exits
     * {@code Aborted} with nothing beneath it walked and <strong>no teardown</strong> — nothing under it
     * acted, so there is nothing to undo.
     * <p>
     * <strong>A failed setup request aborts the suite declaring it.</strong> A setup request fails when
     * its result {@link RequestResult#failed() failed}. The suite's remaining setup requests, its other
     * requests and its subSuites are then not run, its <strong>teardown requests still run</strong> — an
     * earlier setup request may have acted — and it exits {@code Aborted}, the reason naming the setup
     * request that failed. A failure anywhere else is the request's own and aborts nothing, and an
     * aborted suite never aborts its parent. <strong>A setup request that fails once the run is
     * stopping does not abort</strong>: the suite is stopped instead (see <em>Stopping</em>) and exits
     * {@code Cancelled} with no {@link SuiteError}, its teardown running as for any stopped suite.
     * <p>
     * <strong>Every abort is reported twice, from one value</strong>: a {@link SuiteError} with the
     * suite's path and the abort reason is handed to the error consumer, and then
     * {@code SuiteExited(Aborted)} is emitted with the same reason.
     * <p>
     * <strong>At every request</strong>: its handler is resolved, then {@code RequestStarted} is
     * emitted, the request is processed with its {@link RequestOptions}, the result is handed to the
     * results consumer, and {@code RequestFinished} is emitted. Then the walk <strong>pauses</strong> for the result's
     * {@link RequestResult#waitAfterMs() waitAfterMs} before starting anything else — the next request,
     * a subSuite, or leaving the suite — so a suite's elapsed time includes its pacing. A pause ends —
     * or is not begun — on the same check that would stop the next request of its phase from starting
     * (see <em>Stopping</em>): after a setup or main request on a stop or a cancel, after a teardown
     * request on a cancel only, so a graceful stop keeps the teardown's own pacing. It ends within a
     * fraction of a second of that check holding.
     * <p>
     * <strong>Inheritance.</strong> What a suite declares for its requests reaches every request
     * beneath it, at any depth, and nothing outside it — not its parent, not its siblings:
     * <ul>
     *   <li>{@code timeout}: the request's own if it declares one, otherwise the nearest enclosing
     *       suite's; with none declared anywhere, the default applies.</li>
     *   <li>{@code requestHandlers}: merged per protocol from the root down to the request, the nearer
     *       declaration winning where two name the same protocol, and a protocol only an outer suite
     *       names still reaching the request.</li>
     * </ul>
     * Only a {@code null} is "not declared": a {@code timeout} of {@code default} (or blank) is a
     * declaration, overriding what would have been inherited and reading as the default.
     * <p>
     * <strong>Addressing.</strong> The root suite's path is its name; a subSuite's is its parent's path,
     * {@code /}, and its name; a request's is its suite's path, {@code /}, and its name. Requests are
     * numbered from {@code 1} in execution order across the whole walk.
     * <p>
     * <strong>Events.</strong> Every suite that is entered emits {@code SuiteEntered} and later
     * {@code SuiteExited} with the same path, and every event for a node beneath it falls between the
     * two. {@code SuiteExited} carries the milliseconds from entering the suite to leaving it and a
     * status: {@code Completed} when every step ran — whatever the requests in them did —
     * {@code Skipped} or {@code Aborted} as above, and {@code Cancelled} when the walk stopped inside it
     * for a stop. A suite that is skipped, aborted or cancelled leaves its siblings unaffected; only a
     * stop ends them too, by ending the walk.
     * <p>
     * <strong>Stopping</strong> is checked before entering each suite and before starting each request,
     * and a request already running finishes. What a check asks depends on what would start next:
     * <ul>
     *   <li>entering a suite, or starting a setup or main request: whether the run is
     *       {@linkplain RunControl#isStopping() stopping} — a stop or a cancel;</li>
     *   <li>starting a teardown request: whether it is {@linkplain RunControl#isCancelled() cancelled}.</li>
     * </ul>
     * Once a check stops a suite, nothing more of its setup, main requests or subSuites starts. Then
     * <strong>it unwinds</strong>: if any request in it or beneath it has started since it was entered,
     * its teardown requests run, each still checked for a cancel; if none has, nothing in it acted and
     * none run. Then it exits {@code Cancelled}, and its parent is stopped the same way at its next
     * check — so the open suites unwind innermost first. After a cancel no teardown request starts, so
     * every open suite exits {@code Cancelled} at once, innermost first.
     * <p>
     * A suite whose every step had already run when the stop was observed exits {@code Completed} —
     * including one whose teardown was under way, since a stop never interrupts a teardown. One already
     * aborted stays {@code Aborted}, whether its teardown is completed or cut short by a cancel. A walk
     * started on a stopping run emits nothing at all.
     * <p>
     * <strong>What a plan leaves out.</strong> A suite is <em>active</em> when a selected request is in it
     * or beneath it; under a plan that selects all, every suite is. Everything above is about active suites
     * and selected requests; the others are treated as follows.
     * <ul>
     *   <li><strong>An unselected request is passed over</strong> when the walk reaches it: its handler is
     *       not resolved, nothing is sent, and it has no event, no result and no request number. Each var
     *       its response actions' {@code setVars} declares is marked as failed (see
     *       {@link RuntimeData#setVarFailed}) with the reason {@code "That request is not selected"} and
     *       the request's path, so a later read of it fails naming the cause. A var is left as it is when
     *       it holds a value, when it is already marked as failed, or when a selected request anywhere in
     *       the suite captures it too.</li>
     *   <li><strong>An inactive suite is entered silently</strong>: {@code runtimeData}'s current path is
     *       set to its path and its entry evaluated as for any suite, so its {@code setVars} are what a
     *       full run would make them. It emits no event, and an entry that aborts it hands on no
     *       {@link SuiteError}. If its entry skips it, nothing beneath it is visited. If its entry aborts it,
     *       nothing beneath it is entered, and every var its requests capture and the suites beneath it
     *       compute or capture is marked as failed, as for an unselected request but with a reason naming the
     *       suite and why it was aborted: nothing else would report that. Otherwise
     *       its requests are passed over and its subSuites entered silently, in the four-step order
     *       above.</li>
     *   <li><strong>Neither is work a stop ends.</strong> On a stopping run an inactive suite is not
     *       entered, and neither an inactive suite nor an unselected request makes the suite holding it
     *       {@code Cancelled}: a suite with nothing else left to run exits {@code Completed}.</li>
     * </ul>
     *
     * @param plan the suite to walk and which of its requests to run; must not be {@code null}
     * @param runtimeData the run's namespaces, passed to every request; must not be {@code null}
     * @throws BratException if a request's handler cannot be resolved. This is structural and ends the
     *         walk where it stands: the request is not announced, and the suites still open emit no
     *         {@code SuiteExited} — the run's own terminal event is what closes them
     * @throws BratException if the thread is interrupted during a pause, ending the walk the same way
     */
    void walk(RunPlan plan, RuntimeData runtimeData) {
        var walk = new Walk(SelectedNodes.of(plan), runtimeData, new AtomicInteger());
        walkSuite(plan.suite(), SuitePathUtils.root(plan.suite()), InheritedDefaults.NONE, walk);
    }

    /**
     * Walks one suite and everything beneath it, unless the run is already stopping; an inactive one is
     * entered silently.
     *
     * @param suite the suite to walk
     * @param path the suite's own path
     * @param inherited what the enclosing suites declared, not yet including this one
     * @param walk the walk this is part of
     * @return {@code false} if a stop or a cancel ended the walk here or beneath it — including the check
     *         before entering it, in which case nothing was emitted — and {@code true} otherwise, however
     *         the suite itself ended. Always {@code true} for an inactive suite
     */
    private boolean walkSuite(Suite suite, String path, InheritedDefaults inherited, Walk walk) {
        if (!walk.nodes().isActive(path)) {
            enterSilently(suite, path, walk);
            return true;
        }
        if (runControl.isStopping()) {
            return false;
        }
        var requestsAtEntry = walk.requestNo().get();
        var startTime = System.currentTimeMillis();
        eventConsumer.accept(new RunEvent.SuiteEntered(path, suite.name()));
        walk.runtimeData().setCurrentPath(path);

        var entry = entryEvaluator.enter(suite, walk.runtimeData());
        if (entry.isPresent()) {
            exitSuite(path, startTime, entry.get());
            return true;
        }

        var status = runSteps(suite, path, inherited.with(suite), walk, requestsAtEntry);
        exitSuite(path, startTime, status);
        return !(status instanceof SuiteStatus.Cancelled);
    }

    /**
     * Computes the vars of an inactive suite, since a selected request elsewhere may read them. None of its
     * requests run, and nothing about it is reported.
     * <p>
     * Evaluates the suite's {@code setVars} and {@code skipCondition}. Unless those skip or abort it, passes
     * over its requests and does the same for each of its subSuites. If they abort it, marks every var beneath
     * it instead. On a stopping run it does nothing.
     *
     * @param suite the inactive suite
     * @param path its path
     * @param walk the walk this is part of
     */
    private void enterSilently(Suite suite, String path, Walk walk) {
        if (runControl.isStopping()) {
            return;
        }
        walk.runtimeData().setCurrentPath(path);
        var entry = entryEvaluator.enter(suite, walk.runtimeData());
        if (entry.isPresent()) {
            if (entry.get() instanceof SuiteStatus.Aborted aborted) {
                markBeneath(suite, path, "The suite '" + path + "' could not be entered: " + aborted.reason(), walk);
            }
            return;
        }
        passOverRequests(suite, SETUP, path, walk);
        passOverRequests(suite, MAIN, path, walk);
        for (var subSuite : suite.subSuites()) {
            enterSilently(subSuite, SuitePathUtils.child(path, subSuite.name()), walk);
        }
        passOverRequests(suite, TEARDOWN, path, walk);
    }

    /**
     * Marks every var that the requests of an inactive suite capture, and that the suites beneath it compute
     * or capture, at any depth. The suite's own {@code setVars} were evaluated, so each already holds a value
     * or its failure.
     *
     * @param suite the inactive suite that was not entered
     * @param path its path
     * @param reason why nothing beneath it ran
     * @param walk the walk this is part of
     */
    private static void markBeneath(Suite suite, String path, String reason, Walk walk) {
        for (var request : suite.requests()) {
            markCaptures(request, SuitePathUtils.child(path, request.name()), reason, walk);
        }
        for (var subSuite : suite.subSuites()) {
            var subPath = SuitePathUtils.child(path, subSuite.name());
            markFailed(subSuite.setVars().keySet(), subPath, reason, walk);
            markBeneath(subSuite, subPath, reason, walk);
        }
    }

    /**
     * Passes over every request of an inactive suite that declares {@code phase}, in declaration order.
     *
     * @param suite the inactive suite
     * @param phase the phase
     * @param path the suite's path
     * @param walk the walk this is part of
     */
    private void passOverRequests(Suite suite, Phase phase, String path, Walk walk) {
        for (var request : suite.requests()) {
            if (request.phase() == phase) {
                markCaptures(request, SuitePathUtils.child(path, request.name()), NOT_SELECTED, walk);
            }
        }
    }

    /**
     * Marks the vars a request that does not run would have captured.
     *
     * @param request the request
     * @param path its path
     * @param reason why it does not run
     * @param walk the walk this is part of
     */
    private static void markCaptures(Request request, String path, String reason, Walk walk) {
        if (request.responseActions() != null) {
            markFailed(request.responseActions().getSetVars().keySet(), path, reason, walk);
        }
    }

    /**
     * Marks vars as failed, leaving one that holds a value, is already marked, or is captured by a selected
     * request.
     *
     * @param names the vars
     * @param path the path of the node that would have set them
     * @param reason why it did not
     * @param walk the walk this is part of
     */
    private static void markFailed(Set<String> names, String path, String reason, Walk walk) {
        var runtimeData = walk.runtimeData();
        // A mark is stamped with the current path.
        runtimeData.setCurrentPath(path);
        for (var name : names) {
            if (!runtimeData.getVars().containsKey(name)
                    && runtimeData.getTombstone(name) == null
                    && !walk.nodes().captures(name)) {
                runtimeData.setVarFailed(name, reason);
            }
        }
    }

    /**
     * Runs a suite's four steps in order, and unwinds through its teardown when one of the first three
     * does not complete.
     *
     * @param suite the suite being walked
     * @param path the suite's path
     * @param defaults what the suite and its ancestors declared
     * @param walk the walk this is part of
     * @param requestsAtEntry the counter's value when the suite was entered
     * @return how the suite ended: {@code Completed} if every step ran, {@code Aborted} if a setup
     *         request failed, {@code Cancelled} if a stop or a cancel ended it — in the last two cases
     *         after its teardown, where anything in it acted and no cancel cut that short
     */
    private SuiteStatus runSteps(Suite suite, String path, InheritedDefaults defaults, Walk walk, int requestsAtEntry) {
        var stopped = runRequests(suite, SETUP, path, defaults, walk);
        if (stopped.isEmpty()) {
            stopped = runRequests(suite, MAIN, path, defaults, walk);
        }
        if (stopped.isEmpty()) {
            stopped = walkSubSuites(suite, path, defaults, walk);
        }
        if (stopped.isEmpty()) {
            return runRequests(suite, TEARDOWN, path, defaults, walk).orElse(new SuiteStatus.Completed());
        }
        // Unwind only what acted: a request started in or beneath this suite since it was entered.
        // An abort always qualifies, its failed setup request having started. Each teardown request
        // is still checked for a cancel, and one cutting the teardown short does not change why the
        // suite ended.
        if (walk.requestNo().get() > requestsAtEntry) {
            runRequests(suite, TEARDOWN, path, defaults, walk);
        }
        return stopped.get();
    }

    /**
     * Reports how a suite ended: an abort first as a {@link SuiteError}, then the {@code SuiteExited}.
     *
     * @param path the suite's path
     * @param startTime when the suite was entered, in milliseconds
     * @param status how it ended
     */
    private void exitSuite(String path, long startTime, SuiteStatus status) {
        if (status instanceof SuiteStatus.Aborted aborted) {
            errorConsumer.accept(new SuiteError(path, aborted.reason()));
        }
        eventConsumer.accept(new RunEvent.SuiteExited(path, status, System.currentTimeMillis() - startTime));
    }

    /**
     * Walks the subSuites of {@code suite}, in declaration order.
     *
     * @param suite the parent suite
     * @param path the parent's path
     * @param defaults what the parent and its ancestors declared
     * @param walk the walk this is part of
     * @return {@link SuiteStatus.Cancelled} as soon as a stop or a cancel ends the walk, leaving the rest
     *         unentered; empty otherwise, whatever the subSuites themselves ended as
     */
    private Optional<SuiteStatus> walkSubSuites(Suite suite, String path, InheritedDefaults defaults, Walk walk) {
        for (Suite subSuite : suite.subSuites()) {
            if (!walkSuite(subSuite, SuitePathUtils.child(path, subSuite.name()), defaults, walk)) {
                return Optional.of(new SuiteStatus.Cancelled());
            }
        }
        return Optional.empty();
    }

    /**
     * Runs the selected requests of {@code suite} that declare {@code phase}, in declaration order, passing
     * over the others.
     *
     * @param suite the suite declaring them
     * @param phase the step being run
     * @param path the suite's path
     * @param defaults what the suite and its ancestors declared
     * @param walk the walk this is part of
     * @return empty if every selected one of them ran; {@link SuiteStatus.Cancelled} if the stop check for
     *         {@code phase} before one held, or a setup request failed once the run was stopping;
     *         {@link SuiteStatus.Aborted} if {@code phase} is {@code SETUP} and one of them failed
     *         otherwise. Either way the rest are left unstarted
     */
    private Optional<SuiteStatus> runRequests(
            Suite suite, Phase phase, String path, InheritedDefaults defaults, Walk walk) {
        for (Request request : suite.requests()) {
            if (request.phase() != phase) {
                continue;
            }
            var requestPath = SuitePathUtils.child(path, request.name());
            // Before the stop check: passing over is not work a stop ends.
            if (!walk.nodes().runs(requestPath)) {
                markCaptures(request, requestPath, NOT_SELECTED, walk);
                continue;
            }
            if (stopRequested.test(phase)) {
                return Optional.of(new SuiteStatus.Cancelled());
            }
            var coordinates = new RequestCoordinates(
                    requestPath,
                    request.id(),
                    request.name(),
                    request.phase(),
                    walk.requestNo().incrementAndGet());
            // Resolved before the request is announced: a handler this wiring lacks aborts the run,
            // and a RequestStarted with no RequestFinished would leave a listener's test tree holding
            // a node that never ends.
            var handler = protocolRegistry.resolve(request.requestDefinition(), defaults.handlerNames(request));
            eventConsumer.accept(new RunEvent.RequestStarted(coordinates));
            var result =
                    processor.process(request, defaults.options(request), coordinates, walk.runtimeData(), handler);
            resultConsumer.accept(result);
            eventConsumer.accept(new RunEvent.RequestFinished(result));
            pause(result.waitAfterMs(), phase);
            if (phase == SETUP && result.failed()) {
                // A stop can be what failed it - a poll ended while waiting - and then it says nothing
                // about the setup, so the suite is stopped rather than aborted.
                return Optional.of(
                        stopRequested.test(SETUP)
                                ? new SuiteStatus.Cancelled()
                                : new SuiteStatus.Aborted("The setup request '" + request.name() + "' failed"));
            }
        }
        return Optional.empty();
    }

    /**
     * Pauses the walk after a request, ending early when work of the request's phase is to stop.
     *
     * @param millis how long to pause; {@code 0} or less pauses not at all
     * @param phase the phase of the request just finished
     * @throws BratException if the thread is interrupted while pausing; the interrupt flag is restored
     */
    private void pause(long millis, Phase phase) {
        PauseUtils.pause(millis, () -> stopRequested.test(phase), "Interrupted while pausing after a request");
    }
}
