package com.resumeai.common.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestIdContextTest {
    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void acceptsOnlyShortAlphanumericIdentifiers() {
        assertThat(RequestIdContext.isSafe("req-1.a_B")).isTrue();
        assertThat(RequestIdContext.isSafe(null)).isFalse();
        assertThat(RequestIdContext.isSafe("")).isFalse();
        assertThat(RequestIdContext.isSafe("bad id\nforged=log")).isFalse();
        assertThat(RequestIdContext.isSafe("x".repeat(65))).isFalse();
    }

    @Test
    void reusesCurrentIdentifierOrCreatesNewOne() {
        assertThat(RequestIdContext.current()).isEmpty();
        assertThat(RequestIdContext.currentOrNew()).isNotBlank();

        MDC.put(RequestIdContext.MDC_KEY, "req-42");
        assertThat(RequestIdContext.currentOrNew()).isEqualTo("req-42");
    }

    @Test
    void propagatesContextToWorkerThreadAndRestoresItAfterwards() throws Exception {
        MDC.put(RequestIdContext.MDC_KEY, "req-async");
        AtomicReference<String> seen = new AtomicReference<>();
        AtomicReference<String> afterTask = new AtomicReference<>();

        // 在提交线程包装，模拟 TaskDecorator 与 CompletableFuture 的用法。
        Runnable task = RequestIdContext.propagate(() -> seen.set(MDC.get(RequestIdContext.MDC_KEY)));
        CompletableFuture.runAsync(() -> {
            MDC.put(RequestIdContext.MDC_KEY, "worker-own");
            task.run();
            afterTask.set(MDC.get(RequestIdContext.MDC_KEY));
        }).get();

        assertThat(seen.get()).isEqualTo("req-async");
        assertThat(afterTask.get()).isEqualTo("worker-own");
    }
}
