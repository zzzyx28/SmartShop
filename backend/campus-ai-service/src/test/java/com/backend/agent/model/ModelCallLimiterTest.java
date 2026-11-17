package com.backend.agent.model;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.*;
import com.backend.agent.orchestration.RunBudget;
import com.backend.config.AgentRuntimeProperties;
import org.junit.jupiter.api.Test;

class ModelCallLimiterTest {
    @Test void saturatedProviderCapacityDoesNotReserveTokensAndIsReusableAfterReturn() {
        var properties = new AgentRuntimeProperties();
        properties.setMaxConcurrentModelCalls(1); properties.setModelAdmissionWaitMillis(0);
        var limiter = new ModelCallLimiter(properties);
        var budget = new RunBudget(64000, 0);
        try (var inFlight = limiter.acquire(budget)) {
            assertThrows(RunBudget.Exhausted.class, () -> limiter.acquire(budget));
            assertEquals(0, budget.modelCalls());
        }
        try (var available = limiter.acquire(budget)) { assertNotNull(available); }
    }

    @Test void interruptedWaitDoesNotLeakTheProvidersPermit() throws Exception {
        var properties = new AgentRuntimeProperties();
        properties.setMaxConcurrentModelCalls(1); properties.setModelAdmissionWaitMillis(3000);
        var limiter = new ModelCallLimiter(properties);
        var started = new CountDownLatch(1); var cancelled = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try (var inFlight = limiter.acquire(new RunBudget(64000, 0))) {
                var future = executor.submit(() -> {
                    started.countDown();
                    try { limiter.acquire(new RunBudget(64000, 0)).close(); }
                    catch (RunBudget.Cancelled expected) { cancelled.countDown(); }
                });
                assertTrue(started.await(1, TimeUnit.SECONDS)); future.cancel(true);
                assertTrue(cancelled.await(1, TimeUnit.SECONDS));
            }
            try (var available = limiter.acquire(new RunBudget(64000, 0))) { assertNotNull(available); }
        }
    }
}
