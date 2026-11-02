package com.backend.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import com.backend.agent.domain.*;
import com.backend.agent.orchestration.*;
import com.backend.agent.repository.AgentRunRepository;
import com.backend.config.AgentRuntimeProperties;
import com.backend.dao.mongo.ConversationRepository;
import com.backend.entity.ConversationDocument;
import com.backend.service.AiService;
import com.backend.exception.ForbiddenException;
import com.backend.contract.RegistrationDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;

class AgentOrchestrationServiceTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Map<String, AgentRun> store = new ConcurrentHashMap<>();
    private final AgentRuntimeProperties properties = new AgentRuntimeProperties();
    private ExecutorService executor;
    private AgentOrchestrationService service;
    private AgentWorker worker;
    private AiService ai;
    private ConversationRepository conversations;
    private volatile Function<SupervisorAgent.Context, SupervisorDecision> planner;

    @BeforeEach void setUp() {
        var repository = mock(AgentRunRepository.class);
        // Round-trip every read/write. Shared object mocks conceal persistence and recovery defects.
        when(repository.save(any())).thenAnswer(inv -> {
            AgentRun run = inv.getArgument(0);
            AgentRun previous = store.get(run.getId());
            if (previous != null && !Objects.equals(previous.getVersion(), run.getVersion()))
                throw new org.springframework.dao.OptimisticLockingFailureException("stale version");
            run.setVersion(run.getVersion() == null ? 0L : run.getVersion() + 1);
            store.put(run.getId(), copy(run)); return run;
        });
        when(repository.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))).map(this::copy));
        when(repository.findByIdAndUserId(anyString(), anyLong())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0)))
                .filter(r -> r.getUserId().equals(inv.getArgument(1))).map(this::copy));
        when(repository.findByUserIdAndIdempotencyKey(anyLong(), anyString())).thenAnswer(inv -> store.values().stream()
                .filter(r -> r.getUserId().equals(inv.getArgument(0)) && r.getIdempotencyKey().equals(inv.getArgument(1))).findFirst().map(this::copy));
        when(repository.findTop4ByUserIdAndConversationIdOrderByCreatedAtDesc(anyLong(), anyString())).thenAnswer(inv -> store.values().stream()
                .filter(r -> r.getUserId().equals(inv.getArgument(0)) && r.getConversationId().equals(inv.getArgument(1)))
                .sorted(Comparator.comparing(AgentRun::getCreatedAt).reversed()).limit(4).map(this::copy).toList());
        when(repository.findByStatusIn(anyList())).thenAnswer(inv -> store.values().stream()
                .filter(r -> ((List<?>) inv.getArgument(0)).contains(r.getStatus())).map(this::copy).toList());
        worker = mock(AgentWorker.class); ai = mock(AiService.class); conversations = mock(ConversationRepository.class);
        when(worker.execute(any(), anyString(), anyList(), any())).thenAnswer(inv -> evidence((AgentRole) inv.getArgument(0), "source-" + UUID.randomUUID()));
        properties.setTaskTimeoutSeconds(2); properties.setMaxAttempts(1);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        SupervisorAgent supervisor = (context, budget) -> planner.apply(context);
        service = new AgentOrchestrationService(repository, supervisor, worker, new AgentCircuitBreaker(properties),
                new AgentEventStream(properties), properties, executor, new SimpleMeterRegistry(), conversations,
                new OperationDraftValidator(), ai, mapper);
    }
    @AfterEach void close() { executor.close(); }

    @Test void greetingFinishesWithoutExpertsOrReviewer() {
        planner = c -> SupervisorDecision.finish("你好，我可以帮你找活动。", List.of());
        var run = start("你好"); var finalRun = await(run.getId(), RunStatus.COMPLETED);
        assertTrue(finalRun.getTasks().isEmpty()); assertEquals(1, finalRun.getSupervisorRound()); verifyNoInteractions(worker);
    }

    @Test void dynamicallyDelegatesParallelExpertsThenReplansForMissingEvidence() throws Exception {
        var bothStarted = new CountDownLatch(2);
        when(worker.execute(any(), anyString(), anyList(), any())).thenAnswer(inv -> {
            bothStarted.countDown();
            assertTrue(bothStarted.await(1, TimeUnit.SECONDS), "independent experts must run concurrently");
            return evidence(inv.getArgument(0), "source-" + UUID.randomUUID());
        });
        planner = c -> {
            if (c.evidence().isEmpty()) return SupervisorDecision.delegate("并行查询活动与政策", List.of(
                    delegation(AgentRole.ACTIVITY_RESEARCHER, "查询周末活动"), delegation(AgentRole.POLICY_ANALYST, "查询通用取消规则")));
            if (c.evidence().size() == 2) {
                assertEquals(ExpertResult.Status.PARTIAL, c.evidence().get(1).getResult().status());
                return SupervisorDecision.delegate("补查活动专属政策", List.of(new SupervisorDecision.Delegation(
                        AgentRole.POLICY_ANALYST, "核对活动 123 的专属取消截止时间", List.of(c.evidence().getFirst().getTaskId()))));
            }
            return SupervisorDecision.finish("已对比活动及取消规则。", refs(c.evidence()));
        };
        var result = await(start("周末活动与取消规则").getId(), RunStatus.COMPLETED);
        assertEquals(3, result.getTasks().size()); assertEquals(3, result.getSupervisorRound());
        assertEquals(1, result.getTasks().getLast().getDependsOn().size());
        assertTrue(result.getTasks().stream().noneMatch(t -> t.getRole() == AgentRole.QUALITY_REVIEWER));
        assertEquals(List.of(1L, 2L, 3L), result.getEvents().stream().filter(e -> e.getType().equals("SUPERVISOR_THINKING"))
                .map(e -> ((Number) e.getPayload().get("round")).longValue()).toList());
        // TASKS_DELEGATED must retain PENDING snapshots after the live tasks complete.
        var payload = result.getEvents().stream().filter(e -> e.getType().equals("TASKS_DELEGATED")).findFirst().orElseThrow().getPayload();
        assertEquals("PENDING", ((Map<?, ?>) ((List<?>) payload.get("tasks")).getFirst()).get("status"));
    }

    @Test void clarificationCarriesCandidatesIntoNextTurnAndFreezesApprovedCommand() {
        planner = c -> c.evidence().isEmpty()
                ? SupervisorDecision.delegate("查找活动", List.of(delegation(AgentRole.ACTIVITY_RESEARCHER, "提供候选")))
                : new SupervisorDecision(SupervisorDecision.Action.ASK_USER, "需要选择", List.of(), "选择第一个还是第二个？", refs(c.evidence()), null);
        var first = await(start("推荐两个活动").getId(), RunStatus.WAITING_USER);
        assertEquals(TaskPhase.WAITING_USER, first.getPhase());
        planner = c -> {
            assertEquals("选择第一个还是第二个？", c.history().getLast().answer());
            var observations = c.evidence().getFirst().getResult().observations();
            assertEquals(124L, mapper.valueToTree(observations.getFirst().data()).get(1).path("id").asLong());
            return new SupervisorDecision(SupervisorDecision.Action.PROPOSE_OPERATION, "确认具体活动", List.of(), "将报名第二个活动。", List.of(),
                    new OperationDraft(OperationDraft.Action.CREATE, 124L, "ACT-124", "普通票", null, "模型标签会被服务端替换", List.of(observations.getFirst().sourceRef())));
        };
        var second = await(start("那就第二个，帮我报名").getId(), RunStatus.WAITING_APPROVAL);
        assertFalse(second.getOperation().displayLabel().contains("模型标签")); assertEquals(124L, second.getOperation().activityId());
        verifyNoInteractions(ai);
        var receipt = new RegistrationDto(); receipt.setId(99L);
        when(ai.createRegistration(124L, "ACT-124", "普通票")).thenReturn(receipt);
        service.decideApproval(second.getId(), 7L, true);
        var completed = await(second.getId(), RunStatus.COMPLETED);
        assertTrue(completed.getFinalAnswer().contains("99"));
        service.decideApproval(second.getId(), 7L, true);
        verify(ai, times(1)).createRegistration(124L, "ACT-124", "普通票");
        assertEquals(1, completed.getTasks().size()); // deterministic executor, no new model task or reviewer
    }

    @Test void invalidCitationIsFedBackForOneRepair() {
        planner = c -> c.validationFeedback() == null ? SupervisorDecision.finish("伪造的事实", List.of("invented"))
                : SupervisorDecision.finish("缺少可靠依据，请提供活动名称。", List.of());
        var run = await(start("查询").getId(), RunStatus.COMPLETED);
        assertEquals(2, run.getSupervisorRound());
        assertTrue(run.getEvents().stream().anyMatch(e -> e.getType().equals("DECISION_REJECTED")));
    }

    @Test void repeatedDelegationCannotCreateAnInfiniteLoop() {
        planner = c -> SupervisorDecision.delegate("查询", List.of(delegation(AgentRole.ACTIVITY_RESEARCHER, "同一个查询")));
        var run = await(start("查活动").getId(), RunStatus.FAILED);
        assertEquals(1, run.getTasks().size());
        verify(worker, times(1)).execute(any(), anyString(), anyList(), any());
    }

    @Test void plannerCannotDelegateToTransactionOrSupervisor() {
        planner = c -> SupervisorDecision.delegate("越权", List.of(delegation(AgentRole.TRANSACTION_EXECUTOR, "直接报名")));
        var run = await(start("恶意委派").getId(), RunStatus.FAILED);
        assertTrue(run.getTasks().isEmpty()); verifyNoInteractions(worker, ai);
    }

    @Test void boundedPlanningStopsEvenWhenEveryObjectiveIsDifferent() {
        properties.setMaxSupervisorRounds(2);
        planner = c -> SupervisorDecision.delegate("继续", List.of(delegation(AgentRole.ACTIVITY_RESEARCHER, "查询" + c.round())));
        var run = await(start("持续查询").getId(), RunStatus.PARTIALLY_COMPLETED);
        assertEquals(2, run.getTasks().size()); assertTrue(run.getFinalAnswer().contains("上限"));
    }

    @Test void rejectsCrossUserConversationAndRunAccess() {
        var doc = new ConversationDocument(); doc.setUserId(8L);
        when(conversations.findByConversationUuid("other")).thenReturn(Optional.of(doc));
        assertThrows(ForbiddenException.class, () -> service.start("查活动", "other", "key", 7L, "alice", 1));
        planner = c -> SupervisorDecision.finish("你好", List.of());
        var run = await(start("你好").getId(), RunStatus.COMPLETED);
        assertThrows(ForbiddenException.class, () -> service.getOwnedRun(run.getId(), 8L));
    }

    @Test void idempotencyRejectsDifferentPayloadInsteadOfSilentlyReusingRun() {
        planner = c -> SupervisorDecision.finish("你好", List.of());
        var run = service.start("你好", "conversation", "same", 7L, "alice", 1);
        assertEquals(run.getId(), service.start("你好", "conversation", "same", 7L, "alice", 1).getId());
        assertThrows(IllegalStateException.class, () -> service.start("另一个问题", "conversation", "same", 7L, "alice", 1));
        await(run.getId(), RunStatus.COMPLETED);
    }

    @Test void deniedApprovalDoesNotInvokeBusinessMutation() {
        planner = c -> c.evidence().isEmpty() ? SupervisorDecision.delegate("查活动", List.of(delegation(AgentRole.ACTIVITY_RESEARCHER, "查活动")))
                : new SupervisorDecision(SupervisorDecision.Action.PROPOSE_OPERATION, "确认", List.of(), "确认报名活动？", List.of(),
                    new OperationDraft(OperationDraft.Action.CREATE, 123L, "ACT-123", "普通票", null, "", refs(c.evidence())));
        var run = await(start("帮我报名").getId(), RunStatus.WAITING_APPROVAL);
        service.decideApproval(run.getId(), 7L, false);
        await(run.getId(), RunStatus.CANCELLED); verifyNoInteractions(ai);
    }

    @Test void expertFailureIsObservableAndSupervisorCanAskForMoreInformation() {
        when(worker.execute(any(), anyString(), anyList(), any())).thenThrow(new IllegalStateException("unavailable"));
        planner = c -> c.evidence().isEmpty() ? SupervisorDecision.delegate("查活动", List.of(delegation(AgentRole.ACTIVITY_RESEARCHER, "查活动")))
                : new SupervisorDecision(SupervisorDecision.Action.ASK_USER, "缺少证据", List.of(), "查询服务暂不可用，请提供活动编码。", List.of(), null);
        var run = await(start("找活动").getId(), RunStatus.WAITING_USER);
        assertEquals(TaskStatus.FAILED, run.getTasks().getFirst().getStatus());
    }

    @Test void restartExecutesPersistedPendingTasksBeforeNextSupervisorDecision() {
        var task = AgentTaskExecution.builder().taskId("recovered:task-1").role(AgentRole.ACTIVITY_RESEARCHER)
                .objective("已委派但未执行的活动查询").round(1).build();
        var run = AgentRun.builder().id("recovered").userId(7L).conversationId("conversation").query("查活动")
                .intent("DYNAMIC_SUPERVISOR").status(RunStatus.RUNNING).supervisorRound(1)
                .tasks(new ArrayList<>(List.of(task))).version(0L).createdAt(Instant.now()).build();
        store.put(run.getId(), copy(run));
        planner = c -> {
            assertEquals(2, c.round()); assertEquals(TaskStatus.COMPLETED, c.evidence().getFirst().getStatus());
            return SupervisorDecision.finish("恢复后得到查询结果。", refs(c.evidence()));
        };
        service.recoverInterruptedRuns();
        var completed = await(run.getId(), RunStatus.COMPLETED);
        assertEquals(1, completed.getTasks().size());
        verify(worker, times(1)).execute(any(), anyString(), anyList(), any());
    }

    @Test void restartNeverReplaysAnInFlightTransaction() {
        var task = AgentTaskExecution.builder().taskId("uncertain:transaction").role(AgentRole.TRANSACTION_EXECUTOR)
                .objective("已提交的操作").status(TaskStatus.RUNNING).build();
        var run = AgentRun.builder().id("uncertain").userId(7L).conversationId("conversation").query("报名")
                .intent("DYNAMIC_SUPERVISOR").status(RunStatus.RUNNING).tasks(new ArrayList<>(List.of(task)))
                .version(0L).createdAt(Instant.now()).build();
        store.put(run.getId(), copy(run)); service.recoverInterruptedRuns();
        assertTrue(await(run.getId(), RunStatus.PARTIALLY_COMPLETED).getFinalAnswer().contains("待核对"));
        verifyNoInteractions(ai, worker);
    }

    private AgentRun start(String query) { return service.start(query, "conversation", UUID.randomUUID().toString(), 7L, "alice", 1); }
    private SupervisorDecision.Delegation delegation(AgentRole role, String objective) { return new SupervisorDecision.Delegation(role, objective, List.of()); }
    private List<String> refs(List<AgentTaskExecution> tasks) { return tasks.stream().filter(t -> t.getResult() != null)
            .flatMap(t -> t.getResult().observations().stream()).filter(ExpertResult.Observation::success).map(ExpertResult.Observation::sourceRef).toList(); }
    private ExpertResult evidence(AgentRole role, String ref) {
        var data = mapper.valueToTree(List.of(Map.of("id", 123, "activityCode", "ACT-123", "title", "摄影入门", "tierList", List.of(Map.of("tierName", "普通票"))),
                Map.of("id", 124, "activityCode", "ACT-124", "title", "周末摄影", "tierList", List.of(Map.of("tierName", "普通票")))));
        var observation = new ExpertResult.Observation(ref, role == AgentRole.POLICY_ANALYST ? "searchPolicies" : "listUpcomingActivities",
                mapper.createObjectNode(), true, data, "查询成功");
        return new ExpertResult(role == AgentRole.POLICY_ANALYST ? ExpertResult.Status.PARTIAL : ExpertResult.Status.SUCCESS, "已核验",
                List.of(new ExpertResult.Fact("发现活动", List.of(ref))), role == AgentRole.POLICY_ANALYST ? List.of("活动专属规则") : List.of(), "", List.of(observation));
    }
    private AgentRun copy(AgentRun run) { return mapper.convertValue(run, AgentRun.class); }
    private AgentRun await(String id, RunStatus status) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        AgentRun run;
        do {
            run = store.get(id);
            if (run != null && run.getStatus() == status) return copy(run);
            if (run != null && run.getStatus().isTerminal()) fail("Unexpected terminal status: " + run.getStatus() + ", " + run.getError());
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        } while (System.nanoTime() < deadline);
        fail("Timed out waiting for " + status + ", actual " + (run == null ? null : run.getStatus())); return null;
    }
}
