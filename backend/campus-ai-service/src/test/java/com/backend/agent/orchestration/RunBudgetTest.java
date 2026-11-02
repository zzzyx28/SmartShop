package com.backend.agent.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.*;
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
}
