package com.backend.agent.model;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import com.backend.agent.orchestration.RunBudget;
import com.backend.config.AgentRuntimeProperties;
import org.springframework.stereotype.Component;

/** One permit stays occupied until the local HTTP call actually returns, including late returns. */
@Component
public class ModelCallLimiter {
    private final Semaphore permits;
    private final long waitNanos;
    public ModelCallLimiter(AgentRuntimeProperties properties) {
        permits = new Semaphore(properties.getMaxConcurrentModelCalls(), true);
        waitNanos = TimeUnit.MILLISECONDS.toNanos(properties.getModelAdmissionWaitMillis());
    }
    public Permit acquire(RunBudget budget) {
        budget.checkActive();
        try {
            if (!permits.tryAcquire(Math.max(0, Math.min(waitNanos, budget.remainingNanos())), TimeUnit.NANOSECONDS)) {
                budget.checkActive();
                throw new RunBudget.Exhausted("模型调用并发已满，请稍后重试");
            }
            try { budget.checkActive(); }
            catch (RuntimeException e) { permits.release(); throw e; }
            return new Permit();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunBudget.Cancelled();
        }
    }
    public final class Permit implements AutoCloseable {
        private boolean closed;
        @Override public void close() {
            if (!closed) { closed = true; permits.release(); }
        }
    }
}
