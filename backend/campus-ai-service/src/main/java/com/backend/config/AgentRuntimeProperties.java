package com.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.agent")
public class AgentRuntimeProperties {

    public enum PlanningMode { DYNAMIC, SINGLE_PASS, STATIC }
    private PlanningMode planningMode = PlanningMode.DYNAMIC;
    public PlanningMode getPlanningMode() { return planningMode; }
    public void setPlanningMode(PlanningMode value) { planningMode = value; }

    private int maxSupervisorRounds = 8;
    private int maxDelegations = 6;
    private int maxExpertToolCalls = 5;
    private int maxRunTokens = 64000;
    private int maxOutputTokens = 1600;
    private int maxContextChars = 24000;
    private int maxConcurrentRuns = 16;
    private int maxConcurrentRunsPerUser = 2;
    private int maxConcurrentModelCalls = 8;
    private int modelAdmissionWaitMillis = 1000;
    private int runTimeoutSeconds = 120;
    private int approvalTtlSeconds = 300;

    public int getMaxConcurrentRuns() { return maxConcurrentRuns; }
    public void setMaxConcurrentRuns(int value) { maxConcurrentRuns = Math.max(1, value); }
    public int getMaxConcurrentRunsPerUser() { return maxConcurrentRunsPerUser; }
    public void setMaxConcurrentRunsPerUser(int value) { maxConcurrentRunsPerUser = Math.max(1, value); }
    public int getMaxConcurrentModelCalls() { return maxConcurrentModelCalls; }
    public void setMaxConcurrentModelCalls(int value) { maxConcurrentModelCalls = Math.max(1, value); }
    public int getModelAdmissionWaitMillis() { return modelAdmissionWaitMillis; }
    public void setModelAdmissionWaitMillis(int value) { modelAdmissionWaitMillis = Math.max(0, value); }
    public int getRunTimeoutSeconds() { return runTimeoutSeconds; }
    public void setRunTimeoutSeconds(int value) { runTimeoutSeconds = Math.max(1, value); }
    public int getApprovalTtlSeconds() { return approvalTtlSeconds; }
    public void setApprovalTtlSeconds(int value) { approvalTtlSeconds = Math.max(1, value); }

    public int getMaxSupervisorRounds() { return maxSupervisorRounds; }
    public void setMaxSupervisorRounds(int value) { maxSupervisorRounds = Math.max(1, Math.min(16, value)); }
    public int getMaxDelegations() { return maxDelegations; }
    public void setMaxDelegations(int value) { maxDelegations = Math.max(1, Math.min(12, value)); }
    public int getMaxExpertToolCalls() { return maxExpertToolCalls; }
    public void setMaxExpertToolCalls(int value) { maxExpertToolCalls = Math.max(1, Math.min(10, value)); }
    public int getMaxRunTokens() { return maxRunTokens; }
    public void setMaxRunTokens(int value) { maxRunTokens = Math.max(2048, value); }
    public int getMaxOutputTokens() { return maxOutputTokens; }
    public void setMaxOutputTokens(int value) { maxOutputTokens = Math.max(128, Math.min(4096, value)); }
    public int getMaxContextChars() { return maxContextChars; }
    public void setMaxContextChars(int value) { maxContextChars = Math.max(2048, value); }

    /**
     * Number of recent turns replayed by Spring AI ChatMemory advisor.
     */
    private int memoryWindow = 24;

    /**
     * Number of RAG chunks retrieved from the VectorStore.
     */
    private int ragTopK = 5;

    /**
     * Minimum similarity score accepted by the RAG advisor.
     */
    private double ragSimilarityThreshold = 0.2;

    /**
     * Hard deadline for one specialist invocation. Slow agents degrade independently
     * instead of blocking the whole workflow.
     */
    private int taskTimeoutSeconds = 25;

    /**
     * Total attempts for a transiently failed specialist invocation.
     */
    private int maxAttempts = 2;

    /**
     * Maximum number of orchestration events retained in a run document.
     */
    private int maxRunEvents = 200;

    /**
     * Consecutive failures before a specialist circuit is opened temporarily.
     */
    private int circuitBreakerThreshold = 3;

    /**
     * How long an open specialist circuit rejects new work.
     */
    private int circuitBreakerOpenSeconds = 30;

    public int getMemoryWindow() {
        return memoryWindow;
    }

    public void setMemoryWindow(int memoryWindow) {
        this.memoryWindow = Math.max(1, memoryWindow);
    }

    public int getRagTopK() {
        return ragTopK;
    }

    public void setRagTopK(int ragTopK) {
        this.ragTopK = Math.max(1, ragTopK);
    }

    public double getRagSimilarityThreshold() {
        return ragSimilarityThreshold;
    }

    public void setRagSimilarityThreshold(double ragSimilarityThreshold) {
        this.ragSimilarityThreshold = Math.max(0.0, Math.min(1.0, ragSimilarityThreshold));
    }

    public int getTaskTimeoutSeconds() {
        return taskTimeoutSeconds;
    }

    public void setTaskTimeoutSeconds(int taskTimeoutSeconds) {
        this.taskTimeoutSeconds = Math.max(1, taskTimeoutSeconds);
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = Math.max(1, Math.min(5, maxAttempts));
    }

    public int getMaxRunEvents() {
        return maxRunEvents;
    }

    public void setMaxRunEvents(int maxRunEvents) {
        this.maxRunEvents = Math.max(20, maxRunEvents);
    }

    public int getCircuitBreakerThreshold() {
        return circuitBreakerThreshold;
    }

    public void setCircuitBreakerThreshold(int circuitBreakerThreshold) {
        this.circuitBreakerThreshold = Math.max(1, circuitBreakerThreshold);
    }

    public int getCircuitBreakerOpenSeconds() {
        return circuitBreakerOpenSeconds;
    }

    public void setCircuitBreakerOpenSeconds(int circuitBreakerOpenSeconds) {
        this.circuitBreakerOpenSeconds = Math.max(1, circuitBreakerOpenSeconds);
    }
}
