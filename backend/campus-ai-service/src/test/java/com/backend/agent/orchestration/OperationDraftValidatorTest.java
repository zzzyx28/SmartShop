package com.backend.agent.orchestration;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.backend.agent.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class OperationDraftValidatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final OperationDraftValidator validator = new OperationDraftValidator();
    @Test void refusesAmbiguousTicketTierAndFabricatedActivity() {
        var tasks = tasks("listUpcomingActivities", Map.of("id", 123, "title", "摄影", "tierList", List.of(Map.of("tierName", "普通票"), Map.of("tierName", "VIP"))));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(create(123L, null), tasks, 7L));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(create(999L, "VIP"), tasks, 7L));
        assertEquals("报名「摄影」 · VIP", validator.validate(create(123L, "VIP"), tasks, 7L).displayLabel());
    }
    @Test void cancellationRequiresOwnActiveRegistrationFromRegistrationTool() {
        var other = tasks("getMyRegistrations", Map.of("registrationId", 55, "userId", 8, "status", 1, "activityTitle", "摄影"));
        var draft = new OperationDraft(OperationDraft.Action.CANCEL, null, null, null, 55L, "", List.of("source"));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(draft, other, 7L));
        var own = tasks("getMyRegistrations", Map.of("registrationId", 55, "userId", 7, "status", 1, "activityTitle", "摄影"));
        assertEquals(55L, validator.validate(draft, own, 7L).registrationId());
        var cancelled = tasks("getMyRegistrations", Map.of("registrationId", 55, "userId", 7, "status", 2));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(draft, cancelled, 7L));
    }

    @Test void scheduledActivityCannotProduceARegistrationDraft() {
        var source = tasks("listUpcomingActivities", Map.of("id", 123, "title", "春季社团体验日", "phase", "SCHEDULED"));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(create(123L, null), source, 7L));
    }

    private OperationDraft create(Long id, String tier) { return new OperationDraft(OperationDraft.Action.CREATE, id, null, tier, null, "", List.of("source")); }
    private List<AgentTaskExecution> tasks(String tool, Object data) {
        var result = new ExpertResult(ExpertResult.Status.SUCCESS, "查询结果", List.of(), List.of(), "",
                List.of(new ExpertResult.Observation("source", tool, mapper.createObjectNode(), true, mapper.valueToTree(data), "")));
        return List.of(AgentTaskExecution.builder().taskId("task").role(AgentRole.ACTIVITY_RESEARCHER).status(TaskStatus.COMPLETED).result(result).build());
    }
}
