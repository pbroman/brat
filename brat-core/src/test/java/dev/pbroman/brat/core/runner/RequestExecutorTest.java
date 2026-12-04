/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import dev.pbroman.brat.core.api.handler.HttpRequestHandler;
import dev.pbroman.brat.core.api.handler.HttpResponseVars;
import dev.pbroman.brat.core.api.listener.AttemptFinished;
import dev.pbroman.brat.core.data.Condition;
import dev.pbroman.brat.core.data.FlowControl;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.Phase;
import dev.pbroman.brat.core.data.RepeatUntil;
import dev.pbroman.brat.core.data.RequestOptions;
import dev.pbroman.brat.core.data.result.HttpResponse;
import dev.pbroman.brat.core.data.result.RequestCoordinates;
import dev.pbroman.brat.core.data.result.RequestStatus;
import dev.pbroman.brat.core.data.runtime.RuntimeData;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.util.function.UnaryOperator.identity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RequestExecutorTest {

    private static final RequestOptions OPTIONS = new RequestOptions(null, null, Map.of());

    private HttpRequestHandler requestHandler;
    private ConditionEvaluator conditionEvaluator;
    private RequestExecutor underTest;
    private RuntimeData runtimeData;
    private final List<AttemptFinished> attempts = new ArrayList<>();
    /** What the run answers when the executor asks whether to stop; never stops unless a test says so. */
    private Predicate<Phase> stopRequested = phase -> false;

    private final Condition pollCondition = new Condition("isEqualTo", "${response.statusCode}", "200");
    private final HttpRequestDefinition definition =
            new HttpRequestDefinition("http://x/jobs/1", "GET", null, null, Map.of());
    private final RequestCoordinates coordinates = new RequestCoordinates("s/poll", null, "poll", Phase.MAIN, 1);

    @BeforeEach
    void setUp() {
        requestHandler = mock(HttpRequestHandler.class);
        // responseVars is a default method on the protocol interface, so a bare mock answers it with
        // an empty map and the namespace this test asserts on would be the mock's, not HTTP's.
        when(requestHandler.responseVars(any())).thenAnswer(call -> HttpResponseVars.of(call.getArgument(0)));
        conditionEvaluator = mock(ConditionEvaluator.class);
        attempts.clear();
        underTest = new RequestExecutor(conditionEvaluator, attempts::add, phase -> stopRequested.test(phase));
        runtimeData = new RuntimeData(Map.of(), Map.of());
    }

    /** Bounds as {@link PollBounds} would produce them, so a test states only what it varies. */
    private Optional<PollBounds> bounds(String maxAttempts, String wait, String messageOnFail) {
        return PollBounds.of(new FlowControl(null, new RepeatUntil(pollCondition, maxAttempts, wait, messageOnFail)));
    }

    private HttpResponse response(int statusCode) {
        return new HttpResponse(statusCode, Map.of(), "{}");
    }

    /** Stubs the evaluator's verdicts in order; the interpolated condition is the same throughout. */
    private void conditionHolds(Boolean first, Boolean... rest) {
        when(conditionEvaluator.evaluate(any(), any()))
                .thenReturn(
                        new ConditionEvaluator.Evaluation(pollCondition, first),
                        java.util.Arrays.stream(rest)
                                .map(held -> new ConditionEvaluator.Evaluation(pollCondition, held))
                                .toArray(ConditionEvaluator.Evaluation[]::new));
    }

    // ---------- without bounds ----------

    @Test
    void execute_performsOneAttemptWhenThereAreNoBounds() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(200));

        // when
        var status = underTest
                .execute(definition, identity(), OPTIONS, requestHandler, Optional.empty(), coordinates, runtimeData)
                .status();

        // then - no loop, so no condition is consulted and no progress is reported within one
        assertThat(status).isInstanceOf(RequestStatus.Completed.class);
        verify(requestHandler, times(1)).performRequest(any(), any());
        verify(conditionEvaluator, never()).evaluate(any(), any());
        assertThat(attempts).isEmpty();
    }

    @Test
    void execute_erroresWhenAnUnpolledRequestCannotReachTheServer() {
        // given
        when(requestHandler.performRequest(any(), any())).thenThrow(new BratException("Connection refused"));

        // when
        var status = underTest
                .execute(definition, identity(), OPTIONS, requestHandler, Optional.empty(), coordinates, runtimeData)
                .status();

        // then
        assertThat(status)
                .asInstanceOf(type(RequestStatus.Errored.class))
                .extracting(RequestStatus.Errored::message)
                .asString()
                .contains("Connection refused");
    }

    @Test
    void execute_publishesTheResponseSoLaterStepsCanReadIt() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(201));

        // when
        underTest.execute(definition, identity(), OPTIONS, requestHandler, Optional.empty(), coordinates, runtimeData);

        // then - the assertions and captures read the response through the namespace
        assertThat(runtimeData.getResponseVars()).containsEntry("statusCode", 201);
    }

    // ---------- how the loop ends ----------

    @Test
    void execute_stopsAsSoonAsTheConditionHolds() {
        // given - the third attempt is the one that matches
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202), response(202), response(200));
        conditionHolds(false, false, true);

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("5", "0", null),
                        coordinates,
                        runtimeData)
                .status();

        // then
        assertThat(status)
                .asInstanceOf(type(RequestStatus.Completed.class))
                .extracting(RequestStatus.Completed::numAttempts)
                .isEqualTo(3);
        verify(requestHandler, times(3)).performRequest(any(), any());
    }

    @Test
    void execute_completesWhenTheConditionHoldsAfterEarlierAttemptsErrored() {
        // given - the archetypal poll: nothing is listening yet, then it comes up
        when(requestHandler.performRequest(any(), any()))
                .thenThrow(new BratException("Connection refused"))
                .thenReturn(response(200));
        conditionHolds(true);

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("5", "0", null),
                        coordinates,
                        runtimeData)
                .status();

        // then - an errored attempt is a retry, so earlier failures do not decide the outcome
        assertThat(status).isInstanceOf(RequestStatus.Completed.class);
    }

    @Test
    void execute_givesUpWhenTheAttemptsAreExhaustedWithResponses() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("3", "0", "still processing"),
                        coordinates,
                        runtimeData)
                .status();

        // then - never reaching the condition is a failure, not a pass
        assertThat(status).asInstanceOf(type(RequestStatus.GaveUp.class)).satisfies(gaveUp -> {
            assertThat(gaveUp.message()).isEqualTo("still processing");
            assertThat(gaveUp.lastAttempt().numAttempts()).isEqualTo(3);
            assertThat(gaveUp.lastAttempt().responseVars()).containsEntry("statusCode", 202);
        });
    }

    @Test
    void execute_erroresWhenTheAttemptsAreExhaustedAndTheLastAttemptErrored() {
        // given - responses early, a connection failure at the end
        when(requestHandler.performRequest(any(), any()))
                .thenReturn(response(202))
                .thenThrow(new BratException("Connection refused"));
        conditionHolds(false);

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("2", "0", "still processing"),
                        coordinates,
                        runtimeData)
                .status();

        // then - messageOnFail describes a condition that never came true, not a connection failure
        assertThat(status)
                .asInstanceOf(type(RequestStatus.Errored.class))
                .extracting(RequestStatus.Errored::message)
                .asString()
                .contains("Connection refused")
                .doesNotContain("still processing");
    }

    @Test
    void execute_handsTheOptionsToTheHandlerOnEveryAttempt() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202), response(202), response(200));
        conditionHolds(false, false, true);

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("5", "0", null), coordinates, runtimeData);

        // then
        verify(requestHandler, times(3)).performRequest(same(definition), same(OPTIONS));
    }

    @Test
    void execute_countsAnErroredAttemptAgainstTheBudget() {
        // given - every attempt fails to reach the server
        when(requestHandler.performRequest(any(), any())).thenThrow(new BratException("Connection refused"));

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("3", "0", null), coordinates, runtimeData);

        // then - the budget bounds errored attempts too, or a dead host loops forever
        verify(requestHandler, times(3)).performRequest(any(), any());
    }

    @Test
    void execute_doesNotEvaluateTheConditionAfterAnErroredAttempt() {
        // given
        when(requestHandler.performRequest(any(), any())).thenThrow(new BratException("Connection refused"));

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("2", "0", null), coordinates, runtimeData);

        // then - there is no response, so ${response.*} has nothing to resolve against
        verify(conditionEvaluator, never()).evaluate(any(), any());
    }

    @Test
    void execute_erroresImmediatelyWhenTheConditionCannotBeEvaluated() {
        // given - a typo'd func is an authoring error, not a transient one
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        when(conditionEvaluator.evaluate(any(), any())).thenThrow(new BratException("No rule recognizes 'isEqaulTo'"));

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("5", "0", null),
                        coordinates,
                        runtimeData)
                .status();

        // then - retrying it five times with waits cannot make it start working
        assertThat(status).isInstanceOf(RequestStatus.Errored.class);
        verify(requestHandler, times(1)).performRequest(any(), any());
    }

    // ---------- waiting ----------

    @Test
    void execute_waitsBetweenAttempts() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);

        // when - three attempts means two waits
        long start = System.currentTimeMillis();
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("3", "20", null), coordinates, runtimeData);

        // then - a lower bound only. An upper bound cannot distinguish two waits from three here:
        // measured, a cold JVM adds ~330ms to this test, far more than any wait worth using.
        assertThat(System.currentTimeMillis() - start).isGreaterThanOrEqualTo(40);
    }

    @Test
    void execute_doesNotWaitAfterTheFinalAttempt() {
        // given - a one-attempt poll that will give up. The interrupt flag is a deterministic probe
        // for "did it sleep at all": a sleep that happens throws immediately, one that never happens
        // is silent - which wall-clock timing cannot tell apart at this scale
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);

        try {
            Thread.currentThread().interrupt();

            // when
            var status = underTest
                    .execute(
                            definition,
                            identity(),
                            OPTIONS,
                            requestHandler,
                            bounds("1", "100", null),
                            coordinates,
                            runtimeData)
                    .status();

            // then - it reached the give-up without ever waiting; pausing after the final attempt
            // would only delay a give-up that has already been decided
            assertThat(status).isInstanceOf(RequestStatus.GaveUp.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void execute_propagatesAnInterruptRatherThanRecordingIt() {
        // given - an interrupt is cancellation of the run, not a failure of this request
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);
        var pollBounds = bounds("3", "1000", null);

        try {
            Thread.currentThread().interrupt();

            // when / then
            assertThatThrownBy(() -> underTest.execute(
                            definition, identity(), OPTIONS, requestHandler, pollBounds, coordinates, runtimeData))
                    .isInstanceOf(BratException.class)
                    .hasMessageContaining("Interrupted");

            // then - the flag is restored, so a caller's own interrupt checks still see it
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    // ---------- events ----------

    @Test
    void execute_emitsOneAttemptFinishedPerAttempt() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202), response(202), response(200));
        conditionHolds(false, false, true);

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("5", "0", null), coordinates, runtimeData);

        // then - a poll must be visible while it runs, not only when it ends
        assertThat(attempts).hasSize(3);
        assertThat(attempts).extracting(AttemptFinished::attempt).containsExactly(1, 2, 3);
        assertThat(attempts).allSatisfy(event -> {
            assertThat(event.coordinates()).isEqualTo(coordinates);
            assertThat(event.maxAttempts()).isEqualTo(5);
        });
    }

    @Test
    void execute_marksOnlyTheFinalAttemptAsConditionMet() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202), response(200));
        conditionHolds(false, true);

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("5", "0", null), coordinates, runtimeData);

        // then
        assertThat(attempts).extracting(AttemptFinished::conditionMet).containsExactly(false, true);
    }

    @Test
    void execute_carriesTheCauseOnAnErroredAttemptFinished() {
        // given
        when(requestHandler.performRequest(any(), any()))
                .thenThrow(new BratException("Connection refused"))
                .thenReturn(response(200));
        conditionHolds(true);

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("5", "0", null), coordinates, runtimeData);

        // then - thirty identical failures must look different from silence
        assertThat(attempts.getFirst().error()).contains("Connection refused");
        assertThat(attempts.getFirst().conditionMet()).isFalse();
        assertThat(attempts.getLast().error()).isNull();
    }

    @Test
    void execute_reportsTheFinalAttemptsRoundTripTimeNotTheWholePoll() {
        // given
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202), response(200));
        conditionHolds(false, true);

        // when
        long start = System.currentTimeMillis();
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("5", "50", null),
                        coordinates,
                        runtimeData)
                .status();

        // then - an aggregate over response times must not pick up the waits between attempts
        var completed = (RequestStatus.Completed) status;
        assertThat(completed.roundTripTimeMs()).isLessThan(System.currentTimeMillis() - start);
    }

    // ---------- what each attempt sends ----------

    private HttpRequestDefinition signed(int n) {
        return new HttpRequestDefinition("http://x/jobs/1", "GET", null, Map.of("X-Sig", "sig-" + n), Map.of());
    }

    @Test
    void execute_sendsWhatPrepareMakesOfTheDefinition() {
        // given
        var signed = signed(1);
        when(requestHandler.performRequest(any(), any())).thenReturn(response(200));

        // when
        var executed = underTest.execute(
                definition, unused -> signed, OPTIONS, requestHandler, Optional.empty(), coordinates, runtimeData);

        // then
        verify(requestHandler).performRequest(same(signed), any());
        assertThat(executed.sent()).isSameAs(signed);
    }

    @Test
    void execute_preparesEveryAttemptAfreshFromTheDefinitionItself() {
        // given
        var prepared = new ArrayList<HttpRequestDefinition>();
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false, false, true);

        // when
        underTest.execute(
                definition,
                given -> {
                    prepared.add(given);
                    return signed(prepared.size());
                },
                OPTIONS,
                requestHandler,
                bounds("5", "0", null),
                coordinates,
                runtimeData);

        // then - never what an earlier attempt sent, so a signature is computed over the request as written
        assertThat(prepared).hasSize(3).allSatisfy(given -> assertThat(given).isSameAs(definition));
    }

    @Test
    void execute_returnsWhatTheLastAttemptSent() {
        // given
        var count = new int[1];
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false, false, true);

        // when
        var executed = underTest.execute(
                definition,
                given -> signed(++count[0]),
                OPTIONS,
                requestHandler,
                bounds("5", "0", null),
                coordinates,
                runtimeData);

        // then
        assertThat(executed.sent().getHeaders()).containsEntry("X-Sig", "sig-3");
    }

    @Test
    void execute_erroresWithoutSendingWhenPreparingFails() {
        // when
        var executed = underTest.execute(
                definition,
                given -> {
                    throw new BratException("The 'sig' auth handler failed");
                },
                OPTIONS,
                requestHandler,
                Optional.empty(),
                coordinates,
                runtimeData);

        // then - the definition as given, since nothing else was made
        assertThat(executed.status())
                .asInstanceOf(type(RequestStatus.Errored.class))
                .extracting(RequestStatus.Errored::message)
                .asString()
                .contains("The 'sig' auth handler failed");
        assertThat(executed.sent()).isSameAs(definition);
        verify(requestHandler, never()).performRequest(any(), any());
    }

    @Test
    void execute_endsAPollAtOnceWhenPreparingFails() {
        // given - a refusal while preparing fails the same way on every attempt
        var prepared = new int[1];

        // when
        var executed = underTest.execute(
                definition,
                given -> {
                    prepared[0]++;
                    throw new BratException("The request already carries the header 'Authorization'");
                },
                OPTIONS,
                requestHandler,
                bounds("5", "0", null),
                coordinates,
                runtimeData);

        // then - one attempt, reported as errored, and nothing sent
        assertThat(executed.status())
                .asInstanceOf(type(RequestStatus.Errored.class))
                .extracting(RequestStatus.Errored::message)
                .asString()
                .contains("already carries the header 'Authorization'");
        assertThat(executed.sent()).isSameAs(definition);
        assertThat(prepared[0]).isEqualTo(1);
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).error()).contains("already carries the header 'Authorization'");
        verify(requestHandler, never()).performRequest(any(), any());
    }

    // ---------- stopping ----------

    @Test
    void execute_endsAPollErroredWhenAStopIsRequestedBetweenAttempts() {
        // given - a stop arrives while the first attempt is under way
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);
        stopRequested = phase -> attempts.size() >= 1;

        // when
        var executed = underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("5", "0", null), coordinates, runtimeData);

        // then - the attempt finished, no further one started, and the poll says why it ended
        assertThat(executed.status())
                .asInstanceOf(type(RequestStatus.Errored.class))
                .extracting(RequestStatus.Errored::message)
                .isEqualTo("The run was stopped while waiting for the condition");
        assertThat(executed.sent()).isSameAs(definition);
        verify(requestHandler, times(1)).performRequest(any(), any());
    }

    @Test
    void execute_endsALongWaitWithinASliceOfAStop() throws InterruptedException {
        // given - a stop ten seconds before the wait would end
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);
        var stop = new AtomicBoolean();
        stopRequested = phase -> stop.get();
        var stopper = new Thread(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            stop.set(true);
        });
        var started = System.nanoTime();
        stopper.start();

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("3", "10000", null),
                        coordinates,
                        runtimeData)
                .status();
        stopper.join();

        // then
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(2_000L);
        assertThat(status).isInstanceOf(RequestStatus.Errored.class);
        verify(requestHandler, times(1)).performRequest(any(), any());
    }

    @Test
    void execute_asksWhetherToStopWithThePollingRequestsOwnPhase() {
        // given - a teardown poll, which only a cancel may end
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);
        var asked = new ArrayList<Phase>();
        stopRequested = phase -> {
            asked.add(phase);
            return false;
        };
        var teardown = new RequestCoordinates("s/gone", null, "gone", Phase.TEARDOWN, 1);

        // when
        underTest.execute(
                definition, identity(), OPTIONS, requestHandler, bounds("2", "0", null), teardown, runtimeData);

        // then
        assertThat(asked).isNotEmpty().containsOnly(Phase.TEARDOWN);
    }

    @Test
    void execute_completesAPollWhoseConditionHoldsDespiteAStop() {
        // given - stopping throughout; the attempt under way still counts
        when(requestHandler.performRequest(any(), any())).thenReturn(response(200));
        conditionHolds(true);
        stopRequested = phase -> true;

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("5", "0", null),
                        coordinates,
                        runtimeData)
                .status();

        // then
        assertThat(status).isInstanceOf(RequestStatus.Completed.class);
    }

    @Test
    void execute_givesUpRatherThanStoppingAfterTheLastAttempt() {
        // given - stopping throughout, but the last attempt has nothing left to stop
        when(requestHandler.performRequest(any(), any())).thenReturn(response(202));
        conditionHolds(false);
        stopRequested = phase -> true;

        // when
        var status = underTest
                .execute(
                        definition,
                        identity(),
                        OPTIONS,
                        requestHandler,
                        bounds("1", "0", null),
                        coordinates,
                        runtimeData)
                .status();

        // then
        assertThat(status).isInstanceOf(RequestStatus.GaveUp.class);
    }

    @Test
    void execute_doesNotAskWhetherToStopWithoutBounds() {
        // given - whether an unpolled request starts is the walk's decision, not the executor's
        when(requestHandler.performRequest(any(), any())).thenReturn(response(200));
        var asked = new AtomicBoolean();
        stopRequested = phase -> {
            asked.set(true);
            return true;
        };

        // when
        var status = underTest
                .execute(definition, identity(), OPTIONS, requestHandler, Optional.empty(), coordinates, runtimeData)
                .status();

        // then
        assertThat(status).isInstanceOf(RequestStatus.Completed.class);
        assertThat(asked).isFalse();
    }
}
