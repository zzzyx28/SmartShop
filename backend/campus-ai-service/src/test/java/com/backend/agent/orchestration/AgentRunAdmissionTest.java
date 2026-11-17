package com.backend.agent.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import com.backend.config.AgentRuntimeProperties;
import com.backend.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;

class AgentRunAdmissionTest {
    @Test void userIsolationAndApprovalHandoffPreserveTheGlobalLimit() {
        var properties = new AgentRuntimeProperties(); properties.setMaxConcurrentRuns(2); properties.setMaxConcurrentRunsPerUser(1);
        var admission = new AgentRunAdmission(properties);
        var read = admission.acquire("run-1", 1L, false);
        assertThrows(TooManyRequestsException.class, () -> admission.acquire("run-2", 1L, false));
        var anotherUser = admission.acquire("run-3", 2L, false);
        assertThrows(TooManyRequestsException.class, () -> admission.acquire("run-4", 3L, false));
        var approval = admission.acquire("run-1", 1L, true);
        read.close(); read.close(); assertEquals(2, admission.running());
        approval.close(); anotherUser.close(); assertEquals(0, admission.running());
    }
}
