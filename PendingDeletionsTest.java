package com.voicefinance.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PendingDeletionsTest {

    private final PendingDeletions store = new PendingDeletions();

    @Test
    void cannotConsumeBeforeArming() {
        store.register("c", 1L);
        assertThat(store.consume("c", 1L)).isFalse();
    }

    @Test
    void canConsumeOnceAfterArming() {
        store.register("c", 1L);
        store.armAll("c");

        assertThat(store.consume("c", 1L)).isTrue();
        assertThat(store.consume("c", 1L)).isFalse();
    }

    @Test
    void newRequestReplacesAndDisarmsPreviousOne() {
        store.register("c", 1L);
        store.armAll("c");
        store.register("c", 2L);
        store.armAll("c");

        assertThat(store.consume("c", 1L)).isFalse();
        assertThat(store.consume("c", 2L)).isTrue();
    }

    @Test
    void clearDropsPendingRequest() {
        store.register("c", 1L);
        store.armAll("c");
        store.clear("c");

        assertThat(store.consume("c", 1L)).isFalse();
    }
}
