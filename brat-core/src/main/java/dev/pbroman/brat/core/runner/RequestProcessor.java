/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.Optional;
import java.util.function.UnaryOperator;

import dev.pbroman.brat.core.api.data.RequestDefinition;
import dev.pbroman.brat.core.api.handler.RequestHandler;
import dev.pbroman.brat.core.api.handler.ResponseHandler;
import dev.pbroman.brat.core.api.interpolation.ConfigDataInterpolator;
import dev.pbroman.brat.core.api.interpolation.Interpolation;
import dev.pbroman.brat.core.api.reporting.ValueMask;
import dev.pbroman.brat.core.auth.AuthHandlerRegistry;
import dev.pbroman.brat.core.auth.NoneAuthHandler;
import dev.pbroman.brat.core.auth.RequestAuthenticator;
import dev.pbroman.brat.core.data.Auth;
import dev.pbroman.brat.core.data.FlowControl;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.Request;
import dev.pbroman.brat.core.data.RequestOptions;
import dev.pbroman.brat.core.data.result.RequestCoordinates;
import dev.pbroman.brat.core.data.result.RequestResult;
import dev.pbroman.brat.core.data.result.RequestStatus;
import dev.pbroman.brat.core.data.result.ResponseActionsResult;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import dev.pbroman.brat.core.interpolation.configdata.RequestDefinitionInterpolators;
import dev.pbroman.brat.core.util.FailureMessages;
import dev.pbroman.brat.core.util.Require;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs one {@link Request} and returns what happened: interpolate it, decide whether to skip it,
 * perform it, hand the response to the response actions, and record the lot as a
 * {@link RequestResult}.
 * <p>
 * <strong>Nothing escapes a request.</strong> Every failure between accepting a {@code Request} and
 * returning its result becomes part of that result — a definition that cannot be interpolated and a
 * call that cannot be made are both {@link RequestStatus.Errored}, and a failing assertion or capture
 * is data on the {@link ResponseActionsResult}. A
 * {@link BratException} leaves this class only for a <em>structural</em> failure that is not about
 * this request at all: a {@code null} argument, or a missing collaborator.
 * <p>
 * <strong>It does not choose the handler.</strong> Which handler performs a request depends on what
 * the suite tree declares, and only whatever walks that tree knows the answer — so the handler
 * arrives per request while the interpolators, which depend on the definition's type alone, are
 * wired once.
 */
@Slf4j
final class RequestProcessor {

    private final Interpolation interpolation;
    private final RequestDefinitionInterpolators requestDefinitionInterpolators;
    private final ConditionEvaluator conditionEvaluator;
    private final ResponseHandler responseHandler;
    private final ConfigDataInterpolator<FlowControl> flowControlInterpolator;
    private final ConfigDataInterpolator<RequestOptions> requestOptionsInterpolator;
    private final RequestExecutor requestExecutor;
    private final AuthHandlerRegistry authHandlers;
    private final ValueMask mask;

    /**
     * Constructs a processor over the collaborators it delegates to.
     *
     * @param interpolation resolves the tokens in a definition, a skip condition and a capture
     * @param requestDefinitionInterpolators produce the interpolated copy of a request definition,
     *        looked up by its own type
     * @param conditionEvaluator interpolates and answers the skip condition
     * @param responseHandler runs the response actions against the response
     * @param flowControlInterpolator produces the interpolated copy of the flow control, whose
     *        {@code maxAttempts} and {@code waitBetweenAttempts} may themselves be tokens; it leaves
     *        the loop condition authored, for the executor to resolve per attempt
     * @param requestOptionsInterpolator produces the interpolated, validated copy of the request's
     *        options
     * @param requestExecutor performs the request's attempts and says how they ended
     * @param authHandlers the auth handlers a request's {@code auth} type is looked up in
     * @param mask the run's mask, which the credentials auth adds are recorded in
     */
    RequestProcessor(
            Interpolation interpolation,
            RequestDefinitionInterpolators requestDefinitionInterpolators,
            ConditionEvaluator conditionEvaluator,
            ResponseHandler responseHandler,
            ConfigDataInterpolator<FlowControl> flowControlInterpolator,
            ConfigDataInterpolator<RequestOptions> requestOptionsInterpolator,
            RequestExecutor requestExecutor,
            AuthHandlerRegistry authHandlers,
            ValueMask mask) {
        this.interpolation = interpolation;
        this.requestDefinitionInterpolators = requestDefinitionInterpolators;
        this.conditionEvaluator = conditionEvaluator;
        this.responseHandler = responseHandler;
        this.flowControlInterpolator = flowControlInterpolator;
        this.requestOptionsInterpolator = requestOptionsInterpolator;
        this.requestExecutor = requestExecutor;
        this.authHandlers = authHandlers;
        this.mask = mask;
    }

    /**
     * Runs {@code request} and returns its result.
     *
     * <p>
     * <strong>What happens, in order:</strong>
     * <ol>
     *   <li><strong>The skip condition</strong>, when the request declares one, is interpolated and
     *       resolved, before the definition is — there is no point interpolating a request that is
     *       not going to run. Holding means {@link RequestStatus.Skipped} and nothing else runs — no
     *       call, no response actions. A skipped request has <em>not</em> failed.
     *       <p>
     *       <strong>A skip condition that cannot be evaluated</strong> — it fails to interpolate, or
     *       names a func nothing resolves — is {@link RequestStatus.Errored}, and the message says
     *       the skip condition is what failed, so a reader is not sent looking at the URL. The
     *       request carries its <em>authored</em> definition and options, since neither was reached.
     *       <p>
     *       This is the one condition whose failure modes are not symmetric, which is why it errors
     *       rather than defaulting either way. A skip condition is a <strong>guard</strong>: running
     *       the request anyway would perform something the author wrote the guard to prevent, and
     *       recording it as {@link RequestStatus.Skipped} would be green, so nobody would look. Both
     *       hide an authoring error that erroring reports.</li>
     *   <li><strong>The definition is interpolated.</strong> Failing here is
     *       {@link RequestStatus.Errored}, and the result carries the <em>authored</em> definition,
     *       since no interpolated copy exists — {@code ConfigData.isInterpolated()} is how a reader
     *       tells which one arrived.</li>
     *   <li><strong>The options are interpolated</strong>, which also validates them: a timeout that
     *       is not a positive whole number of milliseconds fails here, as
     *       {@link RequestStatus.Errored}, and never reaches an attempt. The result carries the
     *       interpolated definition and the <em>authored</em> options.</li>
     *   <li><strong>The credentials are resolved</strong>, when the options carry an {@code auth}: its
     *       handler is looked up by the interpolated type, once for the whole request. An HTTP request
     *       accepts every registered type; a request of any other protocol accepts only {@code none},
     *       since auth is HTTP-only. A type nothing is registered for, or a type other than
     *       {@code none} on a non-HTTP request, is {@link RequestStatus.Errored} — no attempt is made,
     *       and a polling request is not retried. The message names the type, and for an unregistered
     *       one every registered type. The result carries the interpolated definition and options.</li>
     *   <li><strong>The flow control is interpolated</strong>, when the request declares one, since
     *       {@code waitAfter}, {@code maxAttempts} and {@code waitBetweenAttempts} may be tokens.
     *       Failing here — a value that does not interpolate, or is not a valid number — is
     *       {@link RequestStatus.Errored}: the loop's bounds are not knowable, and guessing them is
     *       how a suite spins. <strong>The loop condition is not interpolated here</strong> —
     *       it reads the response the loop is waiting for, so it is resolved per attempt.</li>
     *   <li><strong>The request is performed, once or repeatedly.</strong> With no
     *       {@code repeatUntil} it runs exactly once. With one, it runs until the condition holds or
     *       the attempts run out — see below. Failing to reach the server is
     *       {@link RequestStatus.Errored} for a request that does not poll. Note what is <em>not</em>
     *       a failure: every status code the server answered with, including 4xx and 5xx, is a
     *       response.
     *       <p>
     *       <strong>Credentials are applied on every attempt</strong>, to the interpolated
     *       definition, before it is sent — so the request handler receives it already
     *       authenticated. Applying them failing — the auth handler throwing, or returning a header
     *       the request already carries — makes the request {@link RequestStatus.Errored} with the
     *       auth handler's message, at once: a polling request is not retried. The result carries
     *       the definition <strong>as the last attempt sent it</strong>, credentials included, or the
     *       interpolated one where that attempt failed before sending.</li>
     *   <li><strong>The response is flattened</strong> into the {@code responseVars} namespace, and
     *       <strong>removed again when this method returns</strong>, on every path. {@code ${response.*}}
     *       therefore means "the response this request just received" and nothing else: no later
     *       request can read it, because by then it is gone. A value needed afterwards is captured
     *       with {@code setVars}, which is what that exists for.</li>
     *   <li><strong>The response actions run</strong>, when the request declares any, and whatever
     *       they produce is carried on the result.</li>
     * </ol>
     *
     * <p>
     * <strong>What a poll can end as</strong> is {@link RequestExecutor}'s to decide and is documented
     * there: the condition holding, the attempts running out with a response in hand, the attempts
     * running out with the final one errored, or a stop of the run ending the wait between two
     * attempts. The bounds it runs within — including what is rejected
     * and what is defaulted — belong to {@link PollBounds}. Neither is restated here, so that neither
     * can drift from it.
     * <p>
     * <strong>Response actions run on {@code Completed} and on {@code GaveUp}</strong>, because in
     * both cases a response exists and the author asked for those checks — "it gave up <em>and</em>
     * the last status was 500" says more than the give-up alone. They do not run on
     * {@code Errored} or {@code Skipped}, where there is no response to run them against.
     * <p>
     * <strong>What the result's numbers mean.</strong>
     * {@code elapsedMs} covers this whole method: interpolation, every attempt, every wait between
     * them, and the response actions. {@code roundTripTimeMs} covers <em>one</em> protocol call — the
     * final attempt's — which is why an aggregate over response times reads that one and not
     * {@code elapsedMs}: a five-attempt poll has a round trip of milliseconds and an elapsed of
     * seconds. {@code numAttempts} is how many attempts were spent, {@code 1} for a request that does
     * not poll. {@code waitAfterMs} is the resolved {@code waitAfter}, which this method does
     * <em>not</em> wait — pausing after a request is the caller's — and is {@code 0} unless the
     * request got as far as its flow control.
     * <p>
     * <strong>What it mutates.</strong>
     * {@code runtimeData} only. Its {@code currentPath} is set from {@code coordinates} first, which is
     * what lets code called further down record where it was without the identity being threaded
     * through every signature — a capture tombstone is the one that needs it. {@code responseVars}
     * is filled when a response arrives and emptied in a {@code finally}, so the namespace cannot
     * outlive the request whatever ends it. {@code vars} gains every successful capture and a
     * tombstone for every failed one, and those <em>do</em> survive: they are the mechanism for
     * keeping something.
     *
     * @param request the request to run; must not be {@code null}
     * @param options what the run resolved for this request, as authored — not yet interpolated;
     *        never {@code null}. The caller assembles it, since only the walk knows what the ancestors
     *        declared
     * @param coordinates where this request sits, which the caller computes — the path is built from
     *        the names from the root down, and only the walk knows the ancestors. Passed rather than
     *        read off {@code runtimeData} so that it cannot be forgotten
     * @param runtimeData the namespaces to resolve against; its {@code currentPath} is
     *        <strong>set</strong> from {@code coordinates} before anything else runs
     * @param handler the handler that performs this request, already selected by the caller; never
     *        {@code null}
     * @return what happened; never {@code null}. Ask {@link RequestResult#failed()} for the verdict,
     *         which the status alone does not give
     * @throws BratException if {@code request}, {@code options}, {@code coordinates},
     *         {@code runtimeData} or {@code handler} is {@code null}, if the request declares no
     *         {@code requestDefinition}, or if no interpolator is registered for that definition's
     *         type. These are structural — a suite that could not be run rather than a request that
     *         failed. A failure belonging to <em>this</em> request never throws: it is
     *         {@link RequestStatus.Errored} on the result
     */
    public RequestResult process(
            Request request,
            RequestOptions options,
            RequestCoordinates coordinates,
            RuntimeData runtimeData,
            RequestHandler<RequestDefinition, Object> handler) {
        Require.nonNull(request, "The request must not be null");
        Require.nonNull(options, "The request options must not be null");
        Require.nonNull(coordinates, "The coordinates must not be null");
        Require.nonNull(runtimeData, "The runtimeData must not be null");
        Require.nonNull(handler, "The request handler must not be null");
        var requestDef = request.requestDefinition();
        Require.nonNull(requestDef, "The request definition must not be null");

        long methodStart = System.currentTimeMillis();
        runtimeData.setCurrentPath(coordinates.path());

        if (request.skipCondition() != null) {
            try {
                var evaluation = conditionEvaluator.evaluate(request.skipCondition(), runtimeData);
                if (evaluation.holds()) {
                    return new RequestResult(
                            coordinates,
                            requestDef,
                            options,
                            new RequestStatus.Skipped("Skipped due to condition " + evaluation.condition()),
                            elapsedMs(methodStart),
                            0,
                            null);
                }
            } catch (Exception e) {
                var message = FailureMessages.causeOf(e, "A condition");
                return errored(
                        coordinates, requestDef, options, "The skip condition failed: " + message, methodStart, 0);
            }
        }

        RequestDefinition interpolatedRequestDef;
        try {
            interpolatedRequestDef =
                    requestDefinitionInterpolators.interpolated(requestDef, interpolation, runtimeData);
        } catch (Exception e) {
            var message = FailureMessages.causeOf(e, "Request definition interpolation");
            return errored(coordinates, requestDef, options, message, methodStart, 0);
        }

        RequestOptions interpolatedOptions;
        try {
            interpolatedOptions = requestOptionsInterpolator.interpolated(options, interpolation, runtimeData);
        } catch (Exception e) {
            var message = FailureMessages.causeOf(e, "Request options interpolation");
            return errored(coordinates, interpolatedRequestDef, options, message, methodStart, 0);
        }

        UnaryOperator<RequestDefinition> authenticate;
        try {
            authenticate = authenticator(interpolatedRequestDef, interpolatedOptions.getAuth());
        } catch (Exception e) {
            var message = FailureMessages.causeOf(e, "Auth");
            return errored(coordinates, interpolatedRequestDef, interpolatedOptions, message, methodStart, 0);
        }

        Optional<PollBounds> pollBounds;
        long waitAfterMs;
        try {
            var flowControl = request.flowControl() == null
                    ? null
                    : flowControlInterpolator.interpolated(request.flowControl(), interpolation, runtimeData);
            pollBounds = PollBounds.of(flowControl);
            waitAfterMs = flowControl == null ? 0 : flowControl.waitAfterMs();
        } catch (Exception e) {
            var message = FailureMessages.causeOf(e, "Flow control");
            return errored(coordinates, interpolatedRequestDef, interpolatedOptions, message, methodStart, 0);
        }

        try {
            var executed = requestExecutor.execute(
                    interpolatedRequestDef,
                    authenticate,
                    interpolatedOptions,
                    handler,
                    pollBounds,
                    coordinates,
                    runtimeData);
            var status = executed.status();
            ResponseActionsResult responseActionsResult = null;
            if (carriesAResponse(status) && request.responseActions() != null) {
                try {
                    responseActionsResult = responseHandler.handleResponse(request.responseActions(), runtimeData);
                } catch (Exception e) {
                    var message = FailureMessages.causeOf(e, "The response actions");
                    return errored(
                            coordinates, executed.sent(), interpolatedOptions, message, methodStart, waitAfterMs);
                }
            }
            return new RequestResult(
                    coordinates,
                    executed.sent(),
                    interpolatedOptions,
                    status,
                    elapsedMs(methodStart),
                    waitAfterMs,
                    responseActionsResult);
        } finally {
            // The response belongs to this request and dies with it, on every path including a
            // structural throw. This is the whole lifecycle: nothing else clears, nothing else must
            // remember to.
            runtimeData.clearResponseVars();
        }
    }

    /**
     * What each attempt does to {@code definition} to apply {@code auth}, decided once per request.
     *
     * @param definition the interpolated definition
     * @param auth the interpolated credentials, or {@code null} where nothing declared any
     * @return {@link UnaryOperator#identity()} for no {@code auth}, and for {@code none} on a
     *         definition that is not an {@link HttpRequestDefinition}; otherwise an operator applying
     *         {@code auth} to {@code definition} through its handler, by {@link RequestAuthenticator}
     * @throws BratException if no handler is registered for {@code auth}'s type, naming it and every
     *         registered type; or if {@code definition} is not an {@link HttpRequestDefinition} — whatever
     *         protocol it names — and the type is not {@code none}, naming the type and the protocol and
     *         saying auth is HTTP-only
     */
    private UnaryOperator<RequestDefinition> authenticator(RequestDefinition definition, Auth auth) {
        if (auth == null) {
            return UnaryOperator.identity();
        }
        if (!(definition instanceof HttpRequestDefinition)) {
            if (NoneAuthHandler.TYPE.equals(auth.getType())) {
                return UnaryOperator.identity();
            } else {
                throw new BratException(String.format(
                        "Auth type '%s' is HTTP-only, defined protocol is '%s'",
                        auth.getType(), definition.protocol()));
            }
        }
        var handler = authHandlers.get(auth.getType());
        // The executor applies this to the definition it was given, so the cast holds.
        return def -> RequestAuthenticator.authenticated(auth, handler, (HttpRequestDefinition) def, mask);
    }

    /**
     * Whether {@code status} ended holding a response, and so whether the response actions have
     * anything to run against.
     * <p>
     * The predicate is deliberately one place rather than a decision repeated per execution path: it
     * is also exactly the condition under which {@code responseVars} holds <em>this</em> status's
     * response, since a completed attempt is the only thing that writes it.
     */
    private static boolean carriesAResponse(RequestStatus status) {
        return status instanceof RequestStatus.Completed || status instanceof RequestStatus.GaveUp;
    }

    /**
     * An errored result for {@code definition} and {@code options}, timed from {@code methodStart}.
     * <p>
     * Every failure site builds the same result, and the only thing that varies is <em>which</em>
     * definition and options it carries — the authored ones before interpolation has run, the
     * interpolated copies after. Passing them as arguments here rather than repeating the whole
     * construction is what keeps the two from being confused, which they were.
     *
     * @param coordinates where this request sits
     * @param definition the definition to report: authored where interpolation had not yet run or
     *        was itself what failed, the interpolated copy otherwise
     * @param options the options to report, on the same terms as {@code definition}
     * @param message why it failed
     * @param methodStart when the request started, for {@code elapsedMs}
     * @param waitAfterMs the resolved pause, or {@code 0} where flow control was not reached
     * @return the errored result
     */
    private static RequestResult errored(
            RequestCoordinates coordinates,
            RequestDefinition definition,
            RequestOptions options,
            String message,
            long methodStart,
            long waitAfterMs) {
        return new RequestResult(
                coordinates,
                definition,
                options,
                new RequestStatus.Errored(message),
                elapsedMs(methodStart),
                waitAfterMs,
                null);
    }

    private static long elapsedMs(long start) {
        return System.currentTimeMillis() - start;
    }
}
