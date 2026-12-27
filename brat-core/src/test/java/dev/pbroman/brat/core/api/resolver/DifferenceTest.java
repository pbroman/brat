/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.api.resolver;

import java.util.stream.Stream;

import dev.pbroman.brat.core.exception.BratException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DifferenceTest {

    static Stream<Difference> everyKind() {
        return Stream.of(
                new Difference.NotEqual("$.token", "s3cr3t", "s3cr3t-too"),
                new Difference.NotMet("$.token", "a valid token", "s3cr3t"),
                new Difference.Missing("$.token"),
                new Difference.Unexpected("$.token"));
    }

    @ParameterizedTest
    @MethodSource("everyKind")
    void toString_namesThePathAndNeverAValue(Difference difference) {
        // when / then
        assertThat(difference.path()).isEqualTo("$.token");
        assertThat(difference.toString()).startsWith("$.token: ").doesNotContain("s3cr3t");
    }

    static Stream<ThrowingCallable> withoutAPath() {
        return Stream.of(
                () -> new Difference.NotEqual(null, 1, 2),
                () -> new Difference.NotMet(null, "a number", 2),
                () -> new Difference.Missing(null),
                () -> new Difference.Unexpected(null));
    }

    @ParameterizedTest
    @MethodSource("withoutAPath")
    void constructor_throwsForANullPath(ThrowingCallable construction) {
        // when / then
        assertThatThrownBy(construction).isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForANullExpectation() {
        // when / then
        assertThatThrownBy(() -> new Difference.NotMet("$", null, 2)).isInstanceOf(BratException.class);
    }
}
