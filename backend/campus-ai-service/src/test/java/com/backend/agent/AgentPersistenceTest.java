package com.backend.agent;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.backend.agent.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

class AgentPersistenceTest {
    @Test void mongoConverterRoundTripsStructuredEvidenceAndImmutableOperation() throws Exception {
        var mapper = new ObjectMapper();
        var conversions = org.springframework.data.mongodb.core.convert.MongoCustomConversions.create(config -> {});
        var mapping = new MongoMappingContext(); mapping.setSimpleTypeHolder(conversions.getSimpleTypeHolder()); mapping.afterPropertiesSet();
        var converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mapping);
        converter.setCustomConversions(conversions); converter.afterPropertiesSet();
        var observation = new ExpertResult.Observation("source-1", "listUpcomingActivities", mapper.readTree("{\"limit\":5}"),
                true, mapper.readTree("[{\"id\":123,\"title\":\"摄影\"}]"), "查询成功");
        var result = new ExpertResult(ExpertResult.Status.SUCCESS, "查询完成", List.of(new ExpertResult.Fact("有摄影活动", List.of("source-1"))),
                List.of(), "", List.of(observation));
        var task = AgentTaskExecution.builder().taskId("task-1").role(AgentRole.ACTIVITY_RESEARCHER).status(TaskStatus.COMPLETED).result(result).build();
        var run = AgentRun.builder().id("run-1").userId(7L).intent("DYNAMIC_SUPERVISOR").status(RunStatus.WAITING_APPROVAL)
                .createdAt(java.time.Instant.now()).tasks(List.of(task)).operation(new OperationDraft(OperationDraft.Action.CREATE, 123L, null, null, null, "摄影", List.of("source-1"))).build();
        var stored = new Document(); converter.write(run, stored);
        assertFalse(stored.toJson().contains("ObjectNode"));
        var restored = converter.read(AgentRun.class, stored);
        assertEquals(run.getOperation(), restored.getOperation());
        var source = restored.getTasks().getFirst().getResult().observations().getFirst();
        assertEquals(123, mapper.valueToTree(source.data()).get(0).path("id").asInt());
        assertEquals("source-1", restored.getTasks().getFirst().getResult().facts().getFirst().sourceRefs().getFirst());
    }
}
