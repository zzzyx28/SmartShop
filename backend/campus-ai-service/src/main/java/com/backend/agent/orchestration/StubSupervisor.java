package com.backend.agent.orchestration;

import java.util.List;
import com.backend.agent.domain.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Explicit smoke-test substitute. This is not the production planner or an evaluation of model quality. */
@Component
@Profile("stub")
public class StubSupervisor implements SupervisorAgent {
    public SupervisorDecision decide(Context context, RunBudget budget) {
        if (context.query().contains("你好") || context.query().contains("做什么"))
            return SupervisorDecision.direct(SupervisorDecision.DirectReplyKind.STUB);
        if (context.evidence().isEmpty()) return SupervisorDecision.delegate("[替身] 验证专家委派接口",
                List.of(new SupervisorDecision.Delegation(AgentRole.ACTIVITY_RESEARCHER, context.query(), List.of())));
        var refs = context.evidence().stream().filter(t -> t.getResult() != null)
                .flatMap(t -> t.getResult().observations().stream()).filter(ExpertResult.Observation::success)
                .map(ExpertResult.Observation::sourceRef).toList();
        return refs.isEmpty() ? SupervisorDecision.direct(SupervisorDecision.DirectReplyKind.STUB)
                : SupervisorDecision.finish("[本地模型替身] 业务查询已完成；仅用于验证编排接口。", refs);
    }
}
