package com.backend.agent.orchestration;

import java.util.List;
import com.backend.agent.domain.AgentRole;
import com.backend.agent.domain.OperationDraft;

public record SupervisorDecision(Action action, String summary, List<Delegation> tasks,
                                 String answer, List<String> evidenceRefs, OperationDraft operation) {
    public enum Action { DELEGATE, ASK_USER, FINISH, PROPOSE_OPERATION }
    public record Delegation(AgentRole agent, String objective, List<String> contextTaskIds) {}
    public record ParallelTasks(String summary, List<Delegation> tasks) {}
    public record Answer(String answer, List<String> evidenceRefs) {}
    public record Proposal(String answer, OperationDraft operation) {}
    public static SupervisorDecision delegate(String summary, List<Delegation> tasks) {
        return new SupervisorDecision(Action.DELEGATE, summary, tasks, null, List.of(), null);
    }
    public static SupervisorDecision finish(String answer, List<String> refs) {
        return new SupervisorDecision(Action.FINISH, "证据已足够，形成答复", List.of(), answer, refs, null);
    }
}
