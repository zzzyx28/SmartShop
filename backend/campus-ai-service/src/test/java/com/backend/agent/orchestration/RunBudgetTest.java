package com.backend.agent.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RunBudgetTest {
    @Test void reservesAcrossParallelCallsAndSettlesActualUsage() throws Exception {
        var budget = new RunBudget(2048, 0);
        int output = budget.reserve(1000, 500);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var competing = executor.submit(() -> assertThrows(RunBudget.Exhausted.class, () -> budget.reserve(1000, 500)));
            competing.get(1, TimeUnit.SECONDS);
        }
        budget.settle(1000, output, 300L);
        assertEquals(300L, budget.used());
        assertTrue(budget.reserve(1000, 500) >= 128);
        assertEquals(2, budget.modelCalls());
    }
    @Test void missingProviderUsageIsChargedConservatively() {
        var budget = new RunBudget(2048, 0);
        int output = budget.reserve(1000, 500);
        budget.settle(1000, output, null);
        assertEquals(1756L, budget.used());
        assertThrows(RunBudget.Exhausted.class, () -> budget.reserve(100, 500));
    }
    @Test void cancellingOneAttemptKeepsSiblingsActiveAndSharesTheirUsage() {
        var parent = new RunBudget(64000, 0);
        var failed = parent.attempt(Duration.ofSeconds(1));
        var sibling = parent.attempt(Duration.ofSeconds(1));
        failed.cancel();
        assertThrows(RunBudget.Cancelled.class, failed::checkActive);
        int output = sibling.reserve(100, 200); sibling.settle(100, output, 50L);
        assertEquals(50, parent.used()); assertEquals(1, parent.modelCalls());
        parent.cancel(); assertThrows(RunBudget.Cancelled.class, sibling::checkActive);
    }
    @Test void cancellationPreventsNewReservationsButStillAllowsInFlightUsageToSettle() {
        var budget = new RunBudget(64000, 0);
        int output = budget.reserve(100, 200); budget.cancel();
        assertThrows(RunBudget.Cancelled.class, () -> budget.reserve(100, 200));
        budget.settle(100, output, 250L); assertEquals(250, budget.used());
    }
    @Test void expiredDeadlinePreventsAnyProviderCall() {
        var budget = new RunBudget(64000, 0, Duration.ZERO);
        assertThrows(RunBudget.DeadlineExceeded.class, () -> budget.reserve(100, 200));
        assertEquals(0, budget.modelCalls());
    }
}
