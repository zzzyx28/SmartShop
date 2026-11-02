package com.backend.agent.orchestration;

import java.util.List;
import com.backend.agent.domain.*;

public interface AgentWorker {
    ExpertResult execute(AgentRole role, String objective, List<AgentTaskExecution> evidence,
                         AgentExecutionContext context);
}
