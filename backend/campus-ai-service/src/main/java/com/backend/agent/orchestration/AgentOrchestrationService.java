package com.backend.agent.orchestration;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import com.backend.agent.domain.*;
import com.backend.agent.repository.AgentRunRepository;
import com.backend.config.AgentRuntimeProperties;
import com.backend.dao.mongo.ConversationRepository;
import com.backend.exception.ForbiddenException;
import com.backend.exception.TooManyRequestsException;
import com.backend.service.AiService;
import com.backend.util.AiRequestContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import lombok.extern.slf4j.Slf4j;

/** The model decides what to do; this executor validates and executes bounded, persisted actions. */
@Service
@Slf4j
public class AgentOrchestrationService {
    private final AgentRunRepository repository;
    private final SupervisorAgent supervisor;
    private final AgentWorker worker;
    private final AgentCircuitBreaker circuitBreaker;
    private final AgentEventStream eventStream;
    private final AgentRuntimeProperties properties;
    private final ExecutorService executor;
    private final MeterRegistry metrics;
    private final ConversationRepository conversations;
    private final OperationDraftValidator operations;
    private final AiService ai;
    private final ObjectMapper mapper;
    private final Object[] locks = java.util.stream.IntStream.range(0, 128).mapToObj(i -> new Object()).toArray();
    private final ConcurrentHashMap<String, AgentRun> active = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RunBudget> runningBudgets = new ConcurrentHashMap<>();
    private final AgentRunAdmission admission;
    private final Queue<String> recoveryQueue = new ConcurrentLinkedQueue<>();
    private final Object recoveryLock = new Object();

    public AgentOrchestrationService(AgentRunRepository repository, SupervisorAgent supervisor, AgentWorker worker,
            AgentCircuitBreaker circuitBreaker, AgentEventStream eventStream, AgentRuntimeProperties properties,
            @Qualifier("agentOrchestrationExecutor") ExecutorService executor, MeterRegistry metrics,
            ConversationRepository conversations, OperationDraftValidator operations, AiService ai, ObjectMapper mapper) {
        this.repository = repository; this.supervisor = supervisor; this.worker = worker;
        this.circuitBreaker = circuitBreaker; this.eventStream = eventStream; this.properties = properties;
        this.executor = executor; this.metrics = metrics; this.conversations = conversations;
        this.operations = operations; this.ai = ai; this.mapper = mapper;
        this.admission = new AgentRunAdmission(properties);
        metrics.gauge("campusclub.agent.executions.active", admission, AgentRunAdmission::running);
    }

    public AgentRun start(String message, String conversationId, String key, Long userId, String username, Integer userType) {
        if (userId == null) throw new ForbiddenException("登录后才能启动 Agent");
        if (!StringUtils.hasText(message) || message.trim().length() > 4000) throw new IllegalArgumentException("message 必须为 1–4000 字符");
        String idempotency = StringUtils.hasText(key) ? key.trim() : UUID.randomUUID().toString();
        if (idempotency.length() > 128) throw new IllegalArgumentException("Idempotency-Key 不能超过 128 字符");
        var existing = repository.findByUserIdAndIdempotencyKey(userId, idempotency);
        if (existing.isPresent()) {
            validateReplay(existing.get(), message, conversationId);
            return existing.get();
        }
        String convId = StringUtils.hasText(conversationId) ? conversationId.trim() : UUID.randomUUID().toString();
        if (convId.length() > 128) throw new IllegalArgumentException("会话标识过长");
        conversations.findByConversationUuid(convId).ifPresent(doc -> {
            if (!userId.equals(doc.getUserId())) throw new ForbiddenException("无权访问该会话");
        });
        List<AgentRun> recent = new ArrayList<>(repository.findTop4ByUserIdAndConversationIdOrderByCreatedAtDesc(userId, convId));
        Collections.reverse(recent);
        var history = recent.stream().filter(r -> r.getStatus().isTerminal())
                .map(r -> new ConversationTurn(r.getQuery(), r.getFinalAnswer(), r.getPhase())).toList();
        var contextTasks = recent.stream().flatMap(r -> r.getTasks().stream())
                .filter(t -> t.getStatus() == TaskStatus.COMPLETED && t.getResult() != null)
                .filter(t -> t.getRole() != AgentRole.TRANSACTION_EXECUTOR).toList();
        if (contextTasks.size() > 8) contextTasks = contextTasks.subList(contextTasks.size() - 8, contextTasks.size());
        var run = AgentRun.builder().id(UUID.randomUUID().toString()).userId(userId).username(username).userType(userType)
                .conversationId(convId).idempotencyKey(idempotency).query(message.trim()).intent("DYNAMIC_SUPERVISOR")
                .planningMode(properties.getPlanningMode().name()).status(RunStatus.QUEUED).history(history).contextTasks(new ArrayList<>(contextTasks))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .executionDeadline(Instant.now().plusSeconds(properties.getRunTimeoutSeconds())).build();
        var permit = admission.acquire(run.getId(), userId, false);
        var event = append(run, "RUN_CREATED", null, AgentRole.SUPERVISOR, "主 Agent 已受理，等待动态规划", Map.of());
        try { repository.save(run); }
        catch (DataIntegrityViolationException duplicate) {
            permit.close();
            var original = repository.findByUserIdAndIdempotencyKey(userId, idempotency).orElseThrow(() -> duplicate);
            validateReplay(original, message, conversationId);
            return original;
        }
        catch (RuntimeException failure) { permit.close(); throw failure; }
        active.put(run.getId(), run);
        eventStream.open(run.getId());
        eventStream.publish(event);
        metrics.counter("campusclub.agent.runs", "event", "started").increment();
        AgentRun accepted = snapshot(run);
        submitExecution(run, permit, () -> execute(run));
        return accepted;
    }

    private void validateReplay(AgentRun existing, String message, String conversationId) {
        if (!existing.getQuery().equals(message.trim()) || (StringUtils.hasText(conversationId)
                && !existing.getConversationId().equals(conversationId.trim())))
            throw new IllegalStateException("幂等键已用于不同问题或会话");
    }

    private void submitExecution(AgentRun run, AgentRunAdmission.Permit permit, Runnable action) {
        try {
            CompletableFuture.runAsync(() -> {
                try { action.run(); }
                finally { permit.close(); }
            }, executor).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    metrics.counter("campusclub.agent.executions.failed").increment();
                    log.error("Agent execution could not persist or complete, runId={}", run.getId(), failure);
                }
            });
        } catch (RuntimeException failure) {
            permit.close();
            end(run, "执行器暂不可用，请稍后重试。", RunStatus.FAILED, "RUN_FAILED");
            throw failure;
        }
    }

    public AgentRun getOwnedRun(String id, Long userId) {
        synchronized (lock(id)) { return snapshot(owned(id, userId)); }
    }
    private AgentRun owned(String id, Long userId) {
        var run = active.get(id);
        if (run != null && Objects.equals(userId, run.getUserId())) return run;
        return repository.findByIdAndUserId(id, userId).orElseThrow(() -> new ForbiddenException("运行不存在或无权访问"));
    }
    public List<AgentRun> listOwnedRuns(Long userId) { return repository.findTop20ByUserIdOrderByCreatedAtDesc(userId); }

    public Flux<AgentRunEvent> streamOwnedEvents(String id, Long userId, long after) {
        synchronized (lock(id)) {
            var run = owned(id, userId);
            var snapshot = run.getEvents().stream().filter(e -> e.getSequence() > after).toList();
            if (run.getStatus().isTerminal()) return Flux.fromIterable(snapshot);
            // Capture the sink before a terminal event can remove it.
            var live = eventStream.live(id, snapshot.stream().mapToLong(AgentRunEvent::getSequence).max().orElse(after));
            return Flux.concat(Flux.fromIterable(snapshot), live);
        }
    }

    public AgentRun decideApproval(String id, Long userId, boolean approved) {
        AgentRun run;
        AgentRunAdmission.Permit permit;
        synchronized (lock(id)) {
            run = owned(id, userId);
            if (run.getStatus().isTerminal() || (run.getApprovedAt() != null && approved)) return snapshot(run);
            if (run.getStatus() != RunStatus.WAITING_APPROVAL || run.getOperation() == null)
                throw new IllegalStateException("当前没有待确认的具体操作草案");
            if (run.getOperationExpiresAt() == null || !run.getOperationExpiresAt().isAfter(Instant.now())) {
                end(run, "操作草案已过期，请重新查询并确认目标。", RunStatus.CANCELLED, "RUN_CANCELLED");
                throw new IllegalStateException("操作草案已过期，请重新查询并确认目标");
            }
            active.putIfAbsent(id, run);
            if (!approved) {
                end(run, "已拒绝操作草案，没有提交报名变更。", RunStatus.CANCELLED, "RUN_CANCELLED");
                return snapshot(run);
            }
            permit = admission.acquire(id, userId, true);
            run.setApprovedAt(Instant.now()); run.setApprovedBy(userId);
            run.setExecutionDeadline(Instant.now().plusSeconds(properties.getRunTimeoutSeconds()));
            run.setStatus(RunStatus.RUNNING); run.setPhase(TaskPhase.EXECUTING);
            var task = AgentTaskExecution.builder().taskId(id + ":transaction").role(AgentRole.TRANSACTION_EXECUTOR)
                    .objective(run.getOperation().displayLabel()).riskLevel(RiskLevel.WRITE_REQUIRES_APPROVAL)
                    .dependsOn(run.getTasks().stream().map(AgentTaskExecution::getTaskId).toList()).build();
            run.getTasks().add(task);
            try {
                saveEvent(run, "APPROVAL_GRANTED", task, "用户已确认具体操作草案", Map.of("operation", run.getOperation(), "task", task));
            } catch (RuntimeException failure) {
                run.getTasks().remove(task); run.setApprovedAt(null); run.setApprovedBy(null);
                run.setStatus(RunStatus.WAITING_APPROVAL); run.setPhase(TaskPhase.READY_TO_CONFIRM);
                permit.close(); throw failure;
            }
        }
        AgentRun approvedRun = run;
        AgentRun response;
        synchronized (lock(id)) { response = snapshot(run); }
        submitExecution(approvedRun, permit, () -> executeOperation(approvedRun));
        return response;
    }

    public AgentRun cancel(String id, Long userId) {
        synchronized (lock(id)) {
            var run = owned(id, userId);
            if (run.getStatus().isTerminal()) return snapshot(run);
            if (run.getPhase() == TaskPhase.EXECUTING) throw new IllegalStateException("操作已提交，需等待业务回执，不能撤销在途操作");
            end(run, "运行已取消。", RunStatus.CANCELLED, "RUN_CANCELLED");
            return snapshot(run);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedRuns() {
        for (var run : repository.findByStatusIn(List.of(RunStatus.QUEUED, RunStatus.RUNNING))) {
            active.put(run.getId(), run); eventStream.open(run.getId());
            if (!"DYNAMIC_SUPERVISOR".equals(run.getIntent())) {
                end(run, "此运行使用旧版编排协议，请重新发起问题。", RunStatus.FAILED, "RUN_FAILED"); continue;
            }
            var transaction = run.getTasks().stream().filter(t -> t.getRole() == AgentRole.TRANSACTION_EXECUTOR).findFirst();
            if (transaction.isPresent()) {
                if (transaction.get().getStatus() == TaskStatus.RUNNING) {
                    end(run, "操作结果待核对，请使用原操作标识 agent:" + run.getId() + " 查询报名回执。", RunStatus.PARTIALLY_COMPLETED, "RUN_COMPLETED");
                } else queueRecovery(run);
            } else {
                run.getTasks().stream().filter(t -> t.getStatus() == TaskStatus.RUNNING).forEach(t -> t.setStatus(TaskStatus.PENDING));
                queueRecovery(run);
            }
        }
        drainRecoveries();
    }

    private void queueRecovery(AgentRun run) {
        run.setStatus(RunStatus.QUEUED);
        if (run.getExecutionDeadline() == null)
            run.setExecutionDeadline(Instant.now().plusSeconds(properties.getRunTimeoutSeconds()));
        saveEvent(run, "RUN_RECOVERED", null, "任务已恢复，等待有界执行名额", Map.of());
        recoveryQueue.offer(run.getId());
    }

    @Scheduled(fixedDelayString = "${app.agent.recovery-poll-ms:1000}")
    public void drainRecoveries() {
        synchronized (recoveryLock) {
            int count = Math.min(recoveryQueue.size(), 100);
            for (int i = 0; i < count; i++) {
                String id = recoveryQueue.poll();
                if (id == null) break;
                synchronized (lock(id)) {
                    var run = active.get(id);
                    if (run == null || run.getStatus() != RunStatus.QUEUED) continue;
                    try {
                        var permit = admission.acquire(id, run.getUserId(), false);
                        boolean write = run.getTasks().stream().anyMatch(t -> t.getRole() == AgentRole.TRANSACTION_EXECUTOR);
                        submitExecution(run, permit, () -> { if (write) executeOperation(run); else execute(run); });
                    } catch (TooManyRequestsException busy) { recoveryQueue.offer(id); }
                }
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.agent.approval-expiry-poll-ms:10000}")
    public void expireApprovals() {
        for (var saved : repository.findByStatusIn(List.of(RunStatus.WAITING_APPROVAL))) {
            synchronized (lock(saved.getId())) {
                var run = active.getOrDefault(saved.getId(), saved);
                if (run.getStatus() == RunStatus.WAITING_APPROVAL && (run.getOperationExpiresAt() == null
                        || !run.getOperationExpiresAt().isAfter(Instant.now())))
                    end(run, "操作草案已过期，请重新查询并确认目标。", RunStatus.CANCELLED, "RUN_CANCELLED");
            }
        }
    }

    private void execute(AgentRun run) {
        var budget = new RunBudget(properties.getMaxRunTokens(), run.getTokensUsed(), run.getModelCalls(),
                Duration.between(Instant.now(), run.getExecutionDeadline()));
        runningBudgets.put(run.getId(), budget);
        try {
            synchronized (lock(run.getId())) {
                if (run.getStatus().isTerminal()) return;
                budget.checkActive();
                run.setStatus(RunStatus.RUNNING);
                saveEvent(run, "PLAN_STARTED", null, "主 Agent 开始观察与决策", Map.of());
            }
            // Resume a persisted delegation before asking the model for another decision.
            executeTasks(run, run.getTasks().stream().filter(t -> t.getStatus() == TaskStatus.PENDING).toList(), budget);
            int invalidDecisions = 0;
            while (!stopped(run) && run.getSupervisorRound() < properties.getMaxSupervisorRounds()) {
                budget.checkActive();
                synchronized (lock(run.getId())) {
                    if (stopped(run)) return;
                    run.setSupervisorRound(run.getSupervisorRound() + 1);
                    saveEvent(run, "SUPERVISOR_THINKING", null, "主 Agent 正在检查证据并选择下一步", Map.of("round", run.getSupervisorRound()));
                }
                try {
                    var context = new SupervisorAgent.Context(run.getQuery(), run.getHistory(), allEvidence(run),
                            run.getSupervisorRound(), properties.getMaxDelegations() - run.getTasks().size(), run.getValidationFeedback());
                    var decision = bounded(AgentRole.SUPERVISOR, attempt -> supervisor.decide(context, attempt), 1, budget);
                    if (stopped(run)) return;
                    validateDecision(run, decision);
                    invalidDecisions = 0;
                    run.setValidationFeedback(null);
                    switch (decision.action()) {
                        case DELEGATE -> {
                            var tasks = registerTasks(run, decision);
                            executeTasks(run, tasks, budget);
                        }
                        case ASK_USER -> {
                            synchronized (lock(run.getId())) {
                                if (stopped(run)) return;
                                run.setAnswerSourceRefs(List.copyOf(decision.evidenceRefs()));
                                end(run, decision.answer(), RunStatus.WAITING_USER, "RUN_NEEDS_INPUT"); return;
                            }
                        }
                        case FINISH, DIRECT_REPLY -> {
                            synchronized (lock(run.getId())) {
                                if (stopped(run)) return;
                                run.setAnswerSourceRefs(List.copyOf(decision.evidenceRefs()));
                                end(run, decision.answer(), hasFailures(run) ? RunStatus.PARTIALLY_COMPLETED : RunStatus.COMPLETED, "RUN_COMPLETED"); return;
                            }
                        }
                        case PROPOSE_OPERATION -> {
                            synchronized (lock(run.getId())) {
                                if (stopped(run)) return;
                                run.setOperation(operations.validate(decision.operation(), allEvidence(run), run.getUserId()));
                                run.setOperationExpiresAt(Instant.now().plusSeconds(properties.getApprovalTtlSeconds()));
                                run.setApprovalRequired(true); run.setApprovalReason(run.getOperation().displayLabel());
                                run.setDraftAnswer(decision.answer()); run.setPhase(TaskPhase.READY_TO_CONFIRM); run.setStatus(RunStatus.WAITING_APPROVAL);
                                saveEvent(run, "APPROVAL_REQUIRED", null, "请确认具体报名操作", Map.of("reason", run.getApprovalReason(),
                                        "draftAnswer", decision.answer(), "operation", run.getOperation(),
                                        "expiresAt", run.getOperationExpiresAt()));
                            }
                            return;
                        }
                    }
                } catch (IllegalArgumentException invalid) {
                    synchronized (lock(run.getId())) {
                        if (stopped(run)) return;
                        if (++invalidDecisions > 1) throw invalid;
                        run.setValidationFeedback(invalid.getMessage());
                        saveEvent(run, "DECISION_REJECTED", null, "调度参数或证据引用无效，要求主 Agent 修正", Map.of());
                    }
                } finally {
                    synchronized (lock(run.getId())) {
                        run.setTokensUsed(budget.used()); run.setModelCalls(budget.modelCalls());
                        repository.save(run);
                    }
                }
            }
            if (!stopped(run)) end(run, "已达到本次任务的规划轮数上限。请缩小查询范围或补充具体目标。", RunStatus.PARTIALLY_COMPLETED, "RUN_COMPLETED");
        } catch (Exception e) {
            if (!stopped(run)) {
                run.setTokensUsed(budget.used()); run.setModelCalls(budget.modelCalls());
                run.setError(e instanceof RunBudget.Exhausted ? e.getMessage() : e.getClass().getSimpleName());
                end(run, e instanceof RunBudget.Exhausted ? e.getMessage() : "本次协作未能完成，请稍后重试。",
                        e instanceof RunBudget.Exhausted ? RunStatus.PARTIALLY_COMPLETED : RunStatus.FAILED,
                        e instanceof RunBudget.Exhausted ? "RUN_COMPLETED" : "RUN_FAILED");
            }
        } finally {
            budget.cancel();
            runningBudgets.remove(run.getId(), budget);
        }
    }

    private void validateDecision(AgentRun run, SupervisorDecision decision) {
        if (decision == null || decision.action() == null) throw new IllegalArgumentException("缺少调度动作");
        if (decision.action() == SupervisorDecision.Action.DELEGATE) {
            if (decision.tasks() == null || decision.tasks().isEmpty() || decision.tasks().size() > 3
                    || decision.tasks().size() + run.getTasks().size() > properties.getMaxDelegations())
                throw new IllegalArgumentException("并行批次或总委派次数超过预算");
            Set<String> available = new HashSet<>(); allEvidence(run).forEach(t -> available.add(t.getTaskId()));
            Set<String> fingerprints = new HashSet<>(); run.getTasks().forEach(t -> fingerprints.add(fingerprint(t.getRole(), t.getObjective(), t.getDependsOn())));
            for (var task : decision.tasks()) {
                if (task.agent() == null || !Set.of(AgentRole.ACTIVITY_RESEARCHER, AgentRole.REGISTRATION_SPECIALIST, AgentRole.POLICY_ANALYST).contains(task.agent())
                        || !StringUtils.hasText(task.objective()) || task.objective().length() > 1000 || task.contextTaskIds() == null
                        || !available.containsAll(task.contextTaskIds())) throw new IllegalArgumentException("角色、子任务或上下文引用无效");
                if (!fingerprints.add(fingerprint(task.agent(), task.objective(), task.contextTaskIds())))
                    throw new IllegalArgumentException("检测到重复委派，请改变查询目标或结束任务");
            }
        } else {
            if (!StringUtils.hasText(decision.answer()) || decision.answer().length() > 8000) throw new IllegalArgumentException("缺少答复或答复过长");
            if (decision.action() == SupervisorDecision.Action.DIRECT_REPLY) {
                if (Arrays.stream(SupervisorDecision.DirectReplyKind.values()).noneMatch(k -> k.answer().equals(decision.answer()))
                        || decision.evidenceRefs() == null || !decision.evidenceRefs().isEmpty())
                    throw new IllegalArgumentException("无证据答复只能使用服务端固定说明");
                return;
            }
            if (decision.action() == SupervisorDecision.Action.FINISH
                    && (decision.evidenceRefs() == null || decision.evidenceRefs().isEmpty()))
                throw new IllegalArgumentException("事实答复缺少成功来源，请先查询或返回固定的无证据说明");
            if (decision.action() == SupervisorDecision.Action.PROPOSE_OPERATION) operations.validate(decision.operation(), allEvidence(run), run.getUserId());
            else {
                Set<String> sources = new HashSet<>();
                allEvidence(run).stream().filter(t -> t.getResult() != null && t.getStatus() == TaskStatus.COMPLETED)
                        .flatMap(t -> t.getResult().observations().stream()).filter(ExpertResult.Observation::success).forEach(o -> sources.add(o.sourceRef()));
                if (decision.evidenceRefs() == null || !sources.containsAll(decision.evidenceRefs())) throw new IllegalArgumentException("答复引用不存在的证据来源");
            }
        }
    }

    private List<AgentTaskExecution> registerTasks(AgentRun run, SupervisorDecision decision) {
        synchronized (lock(run.getId())) {
            if (stopped(run)) return List.of();
            List<AgentTaskExecution> batch = new ArrayList<>();
            for (var planned : decision.tasks()) {
                var task = AgentTaskExecution.builder().taskId(run.getId() + ":task-" + (run.getTasks().size() + 1))
                        .role(planned.agent()).objective(planned.objective()).dependsOn(List.copyOf(planned.contextTaskIds()))
                        .round(run.getSupervisorRound()).riskLevel(RiskLevel.READ_ONLY).build();
                run.getTasks().add(task); batch.add(task);
            }
            saveEvent(run, "TASKS_DELEGATED", null, StringUtils.hasText(decision.summary()) ? decision.summary() : "委派专家核实证据",
                    Map.of("tasks", batch, "round", run.getSupervisorRound()));
            return batch;
        }
    }

    private void executeTasks(AgentRun run, List<AgentTaskExecution> tasks, RunBudget budget) {
        if (tasks.isEmpty()) return;
        // Freeze upstream input before siblings start mutating task state.
        var upstream = allEvidence(run);
        var futures = tasks.stream().map(task -> CompletableFuture.runAsync(() -> {
            if (stopped(run)) return;
            var evidence = upstream.stream().filter(t -> task.getDependsOn().contains(t.getTaskId())).toList();
            long started = System.nanoTime();
            synchronized (lock(run.getId())) {
                if (stopped(run)) return;
                task.setStatus(TaskStatus.RUNNING); task.setStartedAt(Instant.now());
                saveEvent(run, "TASK_STARTED", task, task.getRole().getDisplayName() + "开始执行", Map.of("objective", task.getObjective()));
            }
            try {
                var result = bounded(task.getRole(), attempt -> {
                    synchronized (lock(run.getId())) { task.setAttempts(task.getAttempts() + 1); }
                    var context = new AgentExecutionContext(run.getId(), run.getConversationId(), run.getUserId(), run.getUsername(), run.getUserType(), attempt);
                    return worker.execute(task.getRole(), task.getObjective() + "\n用户原问题：" + run.getQuery(), evidence, context);
                }, properties.getMaxAttempts(), budget);
                synchronized (lock(run.getId())) {
                    if (stopped(run)) return;
                    task.setResult(result); task.setOutput(result.summary()); task.setStatus(TaskStatus.COMPLETED);
                }
            } catch (Exception e) {
                synchronized (lock(run.getId())) {
                    if (stopped(run)) return;
                    task.setStatus(e instanceof TaskTimedOut ? TaskStatus.TIMED_OUT : TaskStatus.FAILED);
                    task.setError(e instanceof RunBudget.Exhausted ? e.getMessage() : e.getClass().getSimpleName());
                }
            }
            synchronized (lock(run.getId())) {
                if (stopped(run)) return;
                task.setFinishedAt(Instant.now()); task.setLatencyMs(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                saveEvent(run, task.getStatus() == TaskStatus.COMPLETED ? "TASK_COMPLETED" : "TASK_FAILED", task,
                        task.getRole().getDisplayName() + (task.getStatus() == TaskStatus.COMPLETED ? "返回证据" : "执行失败"),
                        Map.of("status", task.getStatus(), "attempts", task.getAttempts(), "latencyMs", task.getLatencyMs(), "task", task));
                metrics.timer("campusclub.agent.task.duration", "role", task.getRole().name(), "status", task.getStatus().name())
                        .record(task.getLatencyMs(), TimeUnit.MILLISECONDS);
            }
        }, executor)).toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
    }

    private <T> T bounded(AgentRole role, Function<RunBudget, T> action, int attempts, RunBudget budget) {
        RuntimeException last = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            budget.checkActive();
            circuitBreaker.assertCallAllowed(role);
            var scope = budget.attempt(Duration.ofSeconds(properties.getTaskTimeoutSeconds()));
            Future<T> future = executor.submit(() -> { scope.checkActive(); return action.apply(scope); });
            scope.track(future);
            try {
                T result = future.get(Math.max(1, scope.remainingNanos()), TimeUnit.NANOSECONDS);
                budget.checkActive();
                circuitBreaker.recordSuccess(role); return result;
            } catch (TimeoutException e) {
                scope.cancel(); budget.checkActive();
                circuitBreaker.recordFailure(role); throw new TaskTimedOut();
            } catch (InterruptedException e) {
                scope.cancel(); Thread.currentThread().interrupt(); throw new RunBudget.Cancelled();
            } catch (CancellationException e) {
                throw new RunBudget.Cancelled();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IllegalArgumentException invalid) throw invalid;
                if (cause instanceof RunBudget.Exhausted exhausted) throw exhausted;
                if (cause instanceof RunBudget.Cancelled cancelled) throw cancelled;
                circuitBreaker.recordFailure(role);
                last = cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause);
            } finally {
                scope.cancel(); scope.untrack(future);
            }
        }
        throw Objects.requireNonNull(last);
    }

    private void executeOperation(AgentRun run) {
        var task = run.getTasks().stream().filter(t -> t.getRole() == AgentRole.TRANSACTION_EXECUTOR).findFirst().orElseThrow();
        synchronized (lock(run.getId())) {
            if (run.getStatus().isTerminal()) return;
            if (task.getStatus() == TaskStatus.COMPLETED) { end(run, task.getOutput(), RunStatus.COMPLETED, "RUN_COMPLETED"); return; }
            if (run.getExecutionDeadline() != null && !run.getExecutionDeadline().isAfter(Instant.now())) {
                end(run, "已确认的命令等待执行超时，未提交业务变更，请重新查询并确认。", RunStatus.CANCELLED, "RUN_CANCELLED"); return;
            }
            run.setStatus(RunStatus.RUNNING); run.setPhase(TaskPhase.EXECUTING);
            task.setStatus(TaskStatus.RUNNING); task.setStartedAt(Instant.now()); task.setAttempts(1);
            saveEvent(run, "TASK_STARTED", task, "执行已确认的具体命令", Map.of());
        }
        AiRequestContext.set(new AiRequestContext.Holder(run.getUserId(), run.getUsername(), run.getUserType(), run.getId(), true));
        try {
            var op = run.getOperation();
            String answer;
            if (op.action() == OperationDraft.Action.CREATE) {
                var receipt = ai.createRegistration(op.activityId(), op.activityCode(), op.tierName());
                if (receipt == null || receipt.getId() == null) throw new IllegalStateException("报名回执缺少编号");
                answer = "报名成功：" + op.displayLabel() + "。报名编号：" + receipt.getId();
            } else { ai.cancelRegistration(op.registrationId()); answer = "已取消报名：" + op.displayLabel(); }
            synchronized (lock(run.getId())) {
                task.setStatus(TaskStatus.COMPLETED); task.setOutput(answer); task.setFinishedAt(Instant.now());
                saveEvent(run, "TASK_COMPLETED", task, "业务服务已返回操作回执", Map.of("task", task, "status", task.getStatus()));
                end(run, answer, RunStatus.COMPLETED, "RUN_COMPLETED");
            }
        } catch (Exception e) {
            synchronized (lock(run.getId())) {
                task.setStatus(TaskStatus.FAILED); task.setError(e.getClass().getSimpleName());
                boolean uncertain = e instanceof com.backend.exception.MutationUncertainException;
                String answer = uncertain ? "操作结果待核对，请使用原操作标识 agent:" + run.getId() + " 查询回执。" : "业务服务未确认操作成功，请核对活动状态与报名记录。";
                saveEvent(run, "TASK_FAILED", task, answer, Map.of("task", task, "status", task.getStatus()));
                end(run, answer, RunStatus.PARTIALLY_COMPLETED, "RUN_COMPLETED");
            }
        } finally { AiRequestContext.clear(); }
    }

    private List<AgentTaskExecution> allEvidence(AgentRun run) {
        List<AgentTaskExecution> tasks = new ArrayList<>(run.getContextTasks()); tasks.addAll(run.getTasks()); return List.copyOf(tasks);
    }
    private AgentRun snapshot(AgentRun run) { return mapper.convertValue(run, AgentRun.class); }
    private boolean stopped(AgentRun run) { synchronized (lock(run.getId())) { return run.getStatus().isTerminal(); } }
    private boolean hasFailures(AgentRun run) { return run.getTasks().stream().anyMatch(t -> t.getStatus() == TaskStatus.FAILED || t.getStatus() == TaskStatus.TIMED_OUT); }
    private String fingerprint(AgentRole role, String objective, List<String> refs) {
        return role + ":" + objective.replaceAll("\\s+", "").toLowerCase(Locale.ROOT) + ":" + refs.stream().sorted().toList();
    }
    private Object lock(String id) { return locks[Math.floorMod(id.hashCode(), locks.length)]; }
    private void end(AgentRun run, String answer, RunStatus status, String event) {
        synchronized (lock(run.getId())) {
            if (run.getStatus().isTerminal()) return;
            var budget = runningBudgets.get(run.getId());
            if (budget != null && status == RunStatus.CANCELLED) budget.cancel();
            if (budget != null) { run.setTokensUsed(budget.used()); run.setModelCalls(budget.modelCalls()); }
            run.setStatus(status); run.setPhase(status == RunStatus.WAITING_USER ? TaskPhase.WAITING_USER : TaskPhase.FINISHED);
            run.setFinalAnswer(answer); run.setCompletedAt(Instant.now());
            saveEvent(run, event, null, status == RunStatus.WAITING_USER ? "等待用户补充后继续任务" : "本次协作已结束",
                    Map.of("answer", answer, "status", status, "phase", run.getPhase(), "evidenceRefs", run.getAnswerSourceRefs(),
                            "modelCalls", run.getModelCalls(), "tokensUsed", run.getTokensUsed(), "supervisorRound", run.getSupervisorRound()));
            eventStream.complete(run.getId()); active.remove(run.getId());
            metrics.counter("campusclub.agent.runs", "event", status.name().toLowerCase(Locale.ROOT)).increment();
        }
    }
    private void saveEvent(AgentRun run, String type, AgentTaskExecution task, String message, Map<String, Object> payload) {
        synchronized (lock(run.getId())) {
            var budget = runningBudgets.get(run.getId());
            if (budget != null) { run.setTokensUsed(budget.used()); run.setModelCalls(budget.modelCalls()); }
            var event = append(run, type, task == null ? null : task.getTaskId(), task == null ? AgentRole.SUPERVISOR : task.getRole(), message, payload);
            repository.save(run); eventStream.publish(event);
        }
    }
    private AgentRunEvent append(AgentRun run, String type, String taskId, AgentRole role, String message, Map<String, Object> payload) {
        run.setNextEventSequence(run.getNextEventSequence() + 1); run.setUpdatedAt(Instant.now());
        // Snapshot payloads: later task mutations must not rewrite historical events.
        Map<String, Object> snapshot = mapper.convertValue(payload, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        var event = AgentRunEvent.builder().sequence(run.getNextEventSequence()).type(type).runId(run.getId()).taskId(taskId)
                .role(role).message(message).payload(snapshot).occurredAt(Instant.now()).build();
        run.getEvents().add(event);
        if (run.getEvents().size() > properties.getMaxRunEvents()) run.getEvents().removeFirst();
        return event;
    }
    private static class TaskTimedOut extends RuntimeException {}
}
