package com.backend.agent.orchestration;

import java.util.*;
import com.backend.agent.domain.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Canonicalize operation parameters against actual server-recorded query results. */
@Component
public class OperationDraftValidator {
    private final com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    public OperationDraft validate(OperationDraft draft, List<AgentTaskExecution> tasks, Long userId) {
        if (draft == null || draft.action() == null || draft.sourceRefs() == null || draft.sourceRefs().isEmpty())
            throw new IllegalArgumentException("操作草案缺少动作或证据引用");
        var observations = tasks.stream().filter(t -> t.getStatus() == TaskStatus.COMPLETED && t.getResult() != null)
                .flatMap(t -> t.getResult().observations().stream()).filter(ExpertResult.Observation::success).toList();
        Set<String> known = new HashSet<>();
        observations.forEach(o -> known.add(o.sourceRef()));
        if (!known.containsAll(draft.sourceRefs())) throw new IllegalArgumentException("操作引用了不存在或失败的来源");
        for (var source : observations) {
            if (!draft.sourceRefs().contains(source.sourceRef()) || source.data() == null) continue;
            JsonNode data = mapper.valueToTree(source.data());
            List<JsonNode> rows = data.isArray() ? iterable(data) : List.of(data);
            for (var row : rows) {
                if (draft.action() == OperationDraft.Action.CREATE && Set.of("listUpcomingActivities", "searchActivities",
                        "getActivitiesByClub", "getActivityByTicketCode").contains(source.tool())) {
                    boolean idMatches = draft.activityId() != null && row.path("id").asLong(-1) == draft.activityId();
                    boolean codeMatches = draft.activityCode() != null && draft.activityCode().equals(row.path("activityCode").asText());
                    if ((!idMatches && !codeMatches) || (draft.activityId() != null && !idMatches)
                            || (draft.activityCode() != null && !codeMatches)) continue;
                    if (row.path("phase").isTextual() && !"OPEN".equals(row.path("phase").asText())) {
                        throw new IllegalArgumentException("活动当前不在报名时间内，请查看开放时间或选择其他活动");
                    }
                    String tier = draft.tierName();
                    List<JsonNode> tiers = iterable(row.path("tierList"));
                    if (!tiers.isEmpty()) {
                        if (tier == null && tiers.size() == 1) tier = tiers.getFirst().path("tierName").asText();
                        String selected = tier;
                        if (selected == null || tiers.stream().noneMatch(t -> selected.equals(t.path("tierName").asText())))
                            throw new IllegalArgumentException("请先明确选择查询结果中的票档");
                    } else if (tier != null) throw new IllegalArgumentException("未查询到该票档");
                    return new OperationDraft(OperationDraft.Action.CREATE, row.path("id").asLong(),
                            row.path("activityCode").asText(null), tier, null,
                            "报名「" + row.path("title").asText() + "」" + (tier == null ? "" : " · " + tier), List.copyOf(draft.sourceRefs()));
                }
                if (draft.action() == OperationDraft.Action.CANCEL && Set.of("getMyRegistrations", "getRegistrationDetail").contains(source.tool())
                        && draft.registrationId() != null && row.path("registrationId").asLong(-1) == draft.registrationId()
                        && row.path("userId").asLong(-1) == userId && row.path("status").asInt(-1) == 1) {
                    return new OperationDraft(OperationDraft.Action.CANCEL, null, null, null, draft.registrationId(),
                            "取消「" + row.path("activityTitle").asText() + "」的报名 #" + draft.registrationId(), List.copyOf(draft.sourceRefs()));
                }
            }
        }
        throw new IllegalArgumentException("操作目标未被活动/本人报名查询证实，请先委派专家核对");
    }
    private static List<JsonNode> iterable(JsonNode node) {
        List<JsonNode> rows = new ArrayList<>();
        if (node.isArray()) node.forEach(rows::add);
        return rows;
    }
}
