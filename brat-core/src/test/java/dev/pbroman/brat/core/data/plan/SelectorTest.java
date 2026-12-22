/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data.plan;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SelectorTest {

    @Test
    void selectsAll_isTrueOfAllAndOfASelectorWithNothingAdded() {
        // when / then
        assertThat(Selector.ALL.selectsAll()).isTrue();
        assertThat(Selector.ALL.selecting().tagged().excludingTags().selectsAll())
                .isTrue();
    }

    @Test
    void selectsAll_isFalseOnceAnythingIsAdded() {
        // when / then
        assertThat(Selector.ALL.selecting("order api/refusals/X").selectsAll()).isFalse();
        assertThat(Selector.ALL.tagged("smoke").selectsAll()).isFalse();
        assertThat(Selector.ALL.excludingTags("flaky").selectsAll()).isFalse();
    }

    @Test
    void selecting_addsPathsInOrderEachOnceLeavingTheSelectorItWasCalledOnUnchanged() {
        // given
        var first = Selector.ALL.selecting("a/b");

        // when
        var second = first.selecting("a/c", "a/b");

        // then
        assertThat(second.paths()).containsExactly("a/b", "a/c");
        assertThat(first.paths()).containsExactly("a/b");
    }

    @Test
    void tagged_addsTagsInOrderEachOnceLeavingTheSelectorItWasCalledOnUnchanged() {
        // given
        var first = Selector.ALL.tagged("smoke");

        // when
        var second = first.tagged("orders", "smoke");

        // then
        assertThat(second.tags()).containsExactly("smoke", "orders");
        assertThat(first.tags()).containsExactly("smoke");
    }

    @Test
    void excludingTags_addsTagsInOrderEachOnceLeavingTheSelectorItWasCalledOnUnchanged() {
        // given
        var first = Selector.ALL.excludingTags("flaky");

        // when
        var second = first.excludingTags("wip", "flaky");

        // then
        assertThat(second.excludedTags()).containsExactly("flaky", "wip");
        assertThat(first.excludedTags()).containsExactly("flaky");
    }

    @Test
    void getters_areUnmodifiable() {
        // given
        var selector = Selector.ALL.selecting("a").tagged("b").excludingTags("c");

        // when / then
        assertThatThrownBy(() -> selector.paths().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> selector.tags().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> selector.excludedTags().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void equals_holdsForTheSameEntriesAddedInAnotherOrder() {
        // given
        var one = Selector.ALL.tagged("a", "b").selecting("p");
        var other = Selector.ALL.selecting("p").tagged("b").tagged("a");

        // when / then
        assertThat(one).isEqualTo(other).hasSameHashCodeAs(other);
        assertThat(one).isNotEqualTo(Selector.ALL.tagged("a", "b"));
        assertThat(Selector.ALL.tagged("a")).isNotEqualTo(Selector.ALL.excludingTags("a"));
    }

    @Test
    void describe_isAllForASelectorSelectingEverything() {
        // when / then
        assertThat(Selector.ALL.describe()).isEqualTo("all");
    }

    @Test
    void describe_namesEachKindHeldInTheOrderPathsTagsExcludedTags() {
        // given
        var selector = Selector.ALL
                .excludingTags("flaky", "wip")
                .tagged("smoke", "orders")
                .selecting("a/b", "a/c");

        // when / then
        assertThat(selector.describe()).isEqualTo("select a/b, a/c · tag smoke, orders · not tag flaky, wip");
    }

    @Test
    void describe_leavesOutAKindNotHeld() {
        // when / then
        assertThat(Selector.ALL.tagged("smoke").describe()).isEqualTo("tag smoke");
        assertThat(Selector.ALL.excludingTags("flaky").describe()).isEqualTo("not tag flaky");
        assertThat(Selector.ALL.selecting("a/b").excludingTags("flaky").describe())
                .isEqualTo("select a/b · not tag flaky");
    }

    @Test
    void toString_isTheDescription() {
        // when / then
        assertThat(Selector.ALL.tagged("smoke")).hasToString("tag smoke");
    }
}
