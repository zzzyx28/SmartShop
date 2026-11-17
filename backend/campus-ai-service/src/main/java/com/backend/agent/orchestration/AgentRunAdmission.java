package com.backend.agent.orchestration;

import java.util.HashMap;
import java.util.Map;
import com.backend.config.AgentRuntimeProperties;
import com.backend.exception.TooManyRequestsException;

/** Single-instance admission. Waiting for approval consumes no execution slot. */
public final class AgentRunAdmission {
    private final AgentRuntimeProperties properties;
    private final Map<String, Entry> executions = new HashMap<>();

    public AgentRunAdmission(AgentRuntimeProperties properties) { this.properties = properties; }

    public synchronized Permit acquire(String runId, Long userId, boolean approvalHandoff) {
        Entry existing = executions.get(runId);
        if (existing != null) {
            // The read loop may still be returning after it published WAITING_APPROVAL.
            if (!approvalHandoff || !existing.userId.equals(userId))
                throw new TooManyRequestsException("任务仍在执行，请稍后重试");
            existing.references++;
            return new Permit(runId);
        }
        long userRuns = executions.values().stream().filter(e -> e.userId.equals(userId)).count();
        if (executions.size() >= properties.getMaxConcurrentRuns()
                || userRuns >= properties.getMaxConcurrentRunsPerUser())
            throw new TooManyRequestsException("Agent 并发任务已满，请等待当前任务结束后重试");
        executions.put(runId, new Entry(userId));
        return new Permit(runId);
    }

    public synchronized int running() { return executions.size(); }

    public final class Permit implements AutoCloseable {
        private final String runId;
        private boolean closed;
        private Permit(String runId) { this.runId = runId; }
        @Override public void close() {
            synchronized (AgentRunAdmission.this) {
                if (closed) return;
                closed = true;
                Entry entry = executions.get(runId);
                if (--entry.references == 0) executions.remove(runId);
            }
        }
    }

    private static final class Entry {
        private final Long userId;
        private int references = 1;
        private Entry(Long userId) { this.userId = userId; }
    }
}
