package com.backend.agent.orchestration;

import java.util.List;
import com.backend.agent.domain.AgentRole;
import com.backend.agent.domain.OperationDraft;

public record SupervisorDecision(Action action, String summary, List<Delegation> tasks,
                                 String answer, List<String> evidenceRefs, OperationDraft operation) {
    public enum Action { DELEGATE, ASK_USER, FINISH, DIRECT_REPLY, PROPOSE_OPERATION }
    public enum DirectReplyKind {
        GREETING("你好，我可以帮你查询校园活动、报名记录和政策，也可以在你确认后提交报名或取消操作。"),
        CAPABILITIES("我可以查询活动与票档、本人报名和政策。报名或取消操作需要先核对具体目标，再由你确认。"),
        NO_EVIDENCE("当前没有足够的查询证据，无法确认活动或政策事实。请补充活动名称，或稍后重试。"),
        OUT_OF_SCOPE("我能查询校园活动、本人报名和相关政策，也可以在确认后提交报名或取消。你可以告诉我活动名称或想查的日期范围。"),
        STUB("[本地模型替身] 可以查询活动、报名与政策。动态决策质量需启用真实模型验证。");
        private final String answer;
        DirectReplyKind(String answer) { this.answer = answer; }
        public String answer() { return answer; }
    }
    public record Delegation(AgentRole agent, String objective, List<String> contextTaskIds) {
        public Delegation {
            if (contextTaskIds == null) contextTaskIds = List.of();
        }
    }
    public record ParallelTasks(String summary, List<Delegation> tasks) {}
    public record Answer(String answer, List<String> evidenceRefs) {}
    public record Proposal(String answer, OperationDraft operation) {}
    public record DirectReply(DirectReplyKind kind) {}
    public static SupervisorDecision delegate(String summary, List<Delegation> tasks) {
        return new SupervisorDecision(Action.DELEGATE, summary, tasks, null, List.of(), null);
    }
    public static SupervisorDecision finish(String answer, List<String> refs) {
        return new SupervisorDecision(Action.FINISH, "证据已足够，形成答复", List.of(), answer, refs, null);
    }
    public static SupervisorDecision direct(DirectReplyKind kind) {
        return new SupervisorDecision(Action.DIRECT_REPLY, "返回服务端固定说明", List.of(), kind.answer(), List.of(), null);
    }
}
