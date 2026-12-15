package com.backend.agent.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.*;
import com.backend.agent.model.*;
import com.backend.agent.domain.*;
import com.backend.config.AgentRuntimeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class SpringAiSupervisorTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    @Test void consumesNativeToolCallRatherThanParsingFreeTextPlan() {
        AgentModel model = mock(AgentModel.class);
        when(model.complete(anyList(), anyList(), any())).thenReturn(new AgentModel.Reply("这段文本不是决策", List.of(new AgentModel.Call("call", "delegateTask",
                "{\"agent\":\"POLICY_ANALYST\",\"objective\":\"补查摄影活动取消条款\",\"contextTaskIds\":[\"task-1\"]}"))));
        var decision = new SpringAiSupervisor(model, mapper, new AgentRuntimeProperties()).decide(context(2), new RunBudget(64000, 0));
        assertEquals(SupervisorDecision.Action.DELEGATE, decision.action());
        assertEquals(AgentRole.POLICY_ANALYST, decision.tasks().getFirst().agent());
        assertEquals(List.of("task-1"), decision.tasks().getFirst().contextTaskIds());
    }
    @Test void singlePassAblationCannotDelegateAfterFirstObservation() {
        var properties = new AgentRuntimeProperties(); properties.setPlanningMode(AgentRuntimeProperties.PlanningMode.SINGLE_PASS);
        AgentModel model = mock(AgentModel.class);
        when(model.complete(anyList(), anyList(), any())).thenAnswer(inv -> {
            var tools = (List<org.springframework.ai.openai.api.OpenAiApi.FunctionTool>) inv.getArgument(1);
            assertFalse(tools.stream().anyMatch(t -> t.function().name().startsWith("delegate")));
            return new AgentModel.Reply(null, List.of(new AgentModel.Call("call", "finish", "{\"answer\":\"未找到规则\",\"evidenceRefs\":[]}")));
        });
        assertEquals(SupervisorDecision.Action.FINISH, new SpringAiSupervisor(model, mapper, properties).decide(context(2), new RunBudget(64000, 0)).action());
    }

    @Test void acceptsAnIndependentDelegationWithNoContextTaskIds() {
        AgentModel model = mock(AgentModel.class);
        var call = new AgentModel.Call("call", "delegateTask", """
                {"agent":"REGISTRATION_SPECIALIST","objective":"查询本人有效报名"}
                """);
        when(model.complete(anyList(), anyList(), any())).thenReturn(new AgentModel.Reply(null, List.of(call)));

        var decision = new SpringAiSupervisor(model, mapper, new AgentRuntimeProperties())
                .decide(context(1), new RunBudget(64000, 0));

        assertEquals(List.of(), decision.tasks().getFirst().contextTaskIds());
    }
    @Test void staticBaselineUsesOriginalRouterWithoutModelPlanning() {
        var properties = new AgentRuntimeProperties(); properties.setPlanningMode(AgentRuntimeProperties.PlanningMode.STATIC);
        AgentModel model = mock(AgentModel.class);
        var decision = new SpringAiSupervisor(model, mapper, properties).decide(context(1), new RunBudget(64000, 0));
        assertTrue(decision.tasks().stream().anyMatch(t -> t.agent() == AgentRole.ACTIVITY_RESEARCHER));
        verifyNoInteractions(model);
    }
    @Test void rejectsMultipleActionsInOneTurn() {
        AgentModel model = mock(AgentModel.class);
        var call = new AgentModel.Call("call", "finish", "{}");
        when(model.complete(anyList(), anyList(), any())).thenReturn(new AgentModel.Reply(null, List.of(call, call)));
        assertThrows(IllegalArgumentException.class, () -> new SpringAiSupervisor(model, mapper, new AgentRuntimeProperties()).decide(context(1), new RunBudget(64000, 0)));
    }

    @Test void clarificationWithoutEvidenceReferencesContinuesTheConversation() {
        AgentModel model = mock(AgentModel.class);
        var call = new AgentModel.Call("call", "askUser", "{\"answer\":\"你想报名哪一场活动？\"}");
        when(model.complete(anyList(), anyList(), any())).thenReturn(new AgentModel.Reply(null, List.of(call)));

        var decision = new SpringAiSupervisor(model, mapper, new AgentRuntimeProperties())
                .decide(context(1), new RunBudget(64000, 0));

        assertEquals(SupervisorDecision.Action.ASK_USER, decision.action());
        assertEquals(List.of(), decision.evidenceRefs());
    }

    @Test void directRepliesCannotSmuggleModelGeneratedFactsIntoTheAnswer() {
        mapper.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        AgentModel model = mock(AgentModel.class);
        when(model.complete(anyList(), anyList(), any())).thenReturn(new AgentModel.Reply(null, List.of(new AgentModel.Call("call", "respondDirectly",
                "{\"kind\":\"GREETING\",\"answer\":\"还有100个名额\"}"))));
        var decision = new SpringAiSupervisor(model, mapper, new AgentRuntimeProperties()).decide(context(1), new RunBudget(64000, 0));
        assertEquals(SupervisorDecision.Action.DIRECT_REPLY, decision.action());
        assertEquals(SupervisorDecision.DirectReplyKind.GREETING.answer(), decision.answer());
    }
    @Test void staticBaselineMergesAnalyticsIntoActivityExpertWithinThreeAgentLimit() {
        var properties = new AgentRuntimeProperties(); properties.setPlanningMode(AgentRuntimeProperties.PlanningMode.STATIC);
        var model = mock(AgentModel.class);
        var context = new SupervisorAgent.Context("活动报名与退票规则及人数统计", List.of(), List.of(), 1, 6, null);
        var decision = new SpringAiSupervisor(model, mapper, properties).decide(context, new RunBudget(64000, 0));
        assertEquals(3, decision.tasks().size());
        assertTrue(decision.tasks().stream().filter(t -> t.agent() == AgentRole.ACTIVITY_RESEARCHER)
                .findFirst().orElseThrow().objective().contains("统计"));
        verifyNoInteractions(model);
    }
    private SupervisorAgent.Context context(int round) { return new SupervisorAgent.Context("最近有什么活动", List.of(), List.of(), round, 6, null); }
}
