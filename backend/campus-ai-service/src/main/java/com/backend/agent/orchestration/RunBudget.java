package com.backend.agent.orchestration;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

/** Shared token ledger, with a run deadline and independently cancellable attempt scopes. */
public final class RunBudget {
    private final Ledger ledger;
    private final RunBudget parent;
    private final long deadlineNanos;
    private final Set<Future<?>> futures = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    public RunBudget(long limit, long alreadyUsed) {
        this(new Ledger(limit, alreadyUsed), null, Long.MAX_VALUE);
    }
    public RunBudget(long limit, long alreadyUsed, Duration remaining) {
        this(limit, alreadyUsed, 0, remaining);
    }
    public RunBudget(long limit, long alreadyUsed, int alreadyCalls, Duration remaining) {
        this(new Ledger(limit, alreadyUsed), null, System.nanoTime() + Math.max(0, remaining.toNanos()));
        ledger.modelCalls = alreadyCalls;
    }
    private RunBudget(Ledger ledger, RunBudget parent, long deadlineNanos) {
        this.ledger = ledger; this.parent = parent; this.deadlineNanos = deadlineNanos;
    }
    public RunBudget attempt(Duration timeout) {
        return new RunBudget(ledger, this, System.nanoTime() + timeout.toNanos());
    }
    public void checkActive() {
        if (parent != null) parent.checkActive();
        if (cancelled || Thread.currentThread().isInterrupted()) throw new Cancelled();
        if (remainingNanos() <= 0) throw new DeadlineExceeded();
    }
    public long remainingNanos() {
        long own = deadlineNanos == Long.MAX_VALUE ? Long.MAX_VALUE : deadlineNanos - System.nanoTime();
        return parent == null ? own : Math.min(own, parent.remainingNanos());
    }
    public void track(Future<?> future) {
        futures.add(future);
        if (cancelled) future.cancel(true);
        if (parent != null) parent.track(future);
    }
    public void untrack(Future<?> future) {
        futures.remove(future);
        if (parent != null) parent.untrack(future);
    }
    public void cancel() {
        cancelled = true;
        futures.forEach(future -> future.cancel(true));
    }
    public int reserve(int inputChars, int desiredOutput) {
        checkActive();
        synchronized (ledger) {
            // Admission estimate, not a tokenizer or an exact provider billing cap.
            long input = inputChars + 256L;
            int output = (int) Math.min(desiredOutput, ledger.limit - ledger.used - ledger.reserved - input);
            if (output < 128) throw new Exhausted("本次任务的 token 预算已用完");
            ledger.reserved += input + output;
            ledger.modelCalls++;
            return output;
        }
    }
    public void settle(int inputChars, int output, Long actualTokens) {
        synchronized (ledger) {
            long estimate = inputChars + 256L + output;
            ledger.reserved -= estimate;
            ledger.used += actualTokens == null || actualTokens <= 0 ? estimate : actualTokens;
        }
    }
    public long used() { synchronized (ledger) { return ledger.used; } }
    public int modelCalls() { synchronized (ledger) { return ledger.modelCalls; } }

    private static final class Ledger {
        private final long limit;
        private long used;
        private long reserved;
        private int modelCalls;
        private Ledger(long limit, long used) { this.limit = limit; this.used = used; }
    }
    public static class Exhausted extends RuntimeException {
        public Exhausted(String message) { super(message); }
    }
    public static final class DeadlineExceeded extends Exhausted {
        public DeadlineExceeded() { super("本次任务已超过执行截止时间，请缩小查询范围后重试"); }
    }
    public static final class Cancelled extends RuntimeException {
        public Cancelled() { super("任务已取消"); }
    }
}
