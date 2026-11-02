package com.backend.agent.orchestration;

import java.util.List;
import com.backend.agent.domain.AgentTaskExecution;
import com.backend.agent.domain.ConversationTurn;

public interface SupervisorAgent {
    SupervisorDecision decide(Context context, RunBudget budget);
    record Context(String query, List<ConversationTurn> history, List<AgentTaskExecution> evidence,
                   int round, int remainingDelegations, String validationFeedback) {}
}
