package com.backend.agent.domain;

import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;

/** Model interpretation and server-recorded observations are deliberately separate. */
public record ExpertResult(Status status, String summary, List<Fact> facts,
                           List<String> missingInformation, String suggestedNextStep,
                           List<Observation> observations) {
    public enum Status { SUCCESS, PARTIAL, NO_EVIDENCE }
    public record Fact(String claim, List<String> sourceRefs) {}
    public record Observation(String sourceRef, String tool, Object input,
                              boolean success, Object data, String message) {
        private static final com.fasterxml.jackson.databind.ObjectMapper VALUES = new com.fasterxml.jackson.databind.ObjectMapper();
        public Observation {
            // Persist plain JSON-compatible values; MappingMongoConverter cannot restore Jackson's node internals.
            if (input instanceof JsonNode node) input = VALUES.convertValue(node, Object.class);
            if (data instanceof JsonNode node) data = VALUES.convertValue(node, Object.class);
        }
    }
    public record Submission(Status status, String summary, List<Fact> facts,
                             List<String> missingInformation, String suggestedNextStep) {}
}
