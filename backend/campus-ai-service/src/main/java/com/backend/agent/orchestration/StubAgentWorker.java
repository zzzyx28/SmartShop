package com.backend.agent.orchestration;

import java.util.*;
import com.backend.agent.domain.*;
import com.backend.service.AiService;
import com.backend.util.AiRequestContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("stub")
public class StubAgentWorker implements AgentWorker {
    private final AiService ai;
    private final ObjectMapper mapper;
    public StubAgentWorker(AiService ai, ObjectMapper mapper) { this.ai = ai; this.mapper = mapper; }
    public ExpertResult execute(AgentRole role, String objective, List<AgentTaskExecution> evidence, AgentExecutionContext context) {
        AiRequestContext.set(new AiRequestContext.Holder(context.userId(), context.username(), context.userType()));
        try {
            if (role == AgentRole.POLICY_ANALYST) return new ExpertResult(ExpertResult.Status.NO_EVIDENCE,
                    "[替身] 未执行真实政策检索", List.of(), List.of("真实政策证据"), "启用真实模型后检索", List.of());
            String tool = role == AgentRole.REGISTRATION_SPECIALIST ? "getMyRegistrations" : "listUpcomingActivities";
            Object data = role == AgentRole.REGISTRATION_SPECIALIST ? ai.getMyRegistrations() : ai.listUpcomingActivities(5);
            String ref = "stub-source:" + UUID.randomUUID();
            var source = new ExpertResult.Observation(ref, tool, mapper.createObjectNode(), true, mapper.valueToTree(data), "[替身] 实际业务查询");
            return new ExpertResult(ExpertResult.Status.SUCCESS, "[替身] 已完成业务查询", List.of(new ExpertResult.Fact("查询结果见业务来源", List.of(ref))),
                    List.of(), "", List.of(source));
        } finally { AiRequestContext.clear(); }
    }
}
