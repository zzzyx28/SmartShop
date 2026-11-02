package com.backend.agent.orchestration;

/** Shared across parallel experts. Reserve before each model call, settle using provider usage. */
public final class RunBudget {
    private final long limit;
    private long used;
    private long reserved;
    private int modelCalls;
    public RunBudget(long limit, long alreadyUsed) { this.limit = limit; this.used = alreadyUsed; }
    public synchronized int reserve(int inputChars, int desiredOutput) {
        // Conservative admission estimate: one token per UTF-16 character, plus protocol overhead.
        long input = inputChars + 256L;
        int output = (int) Math.min(desiredOutput, limit - used - reserved - input);
        if (output < 128) throw new Exhausted("本次任务的 token 预算已用完");
        reserved += input + output;
        modelCalls++;
        return output;
    }
    public synchronized void settle(int inputChars, int output, Long actualTokens) {
        long estimate = inputChars + 256L + output;
        reserved -= estimate;
        used += actualTokens == null || actualTokens <= 0 ? estimate : actualTokens;
    }
    public synchronized long used() { return used; }
    public synchronized int modelCalls() { return modelCalls; }
    public static class Exhausted extends RuntimeException {
        public Exhausted(String message) { super(message); }
    }
}
