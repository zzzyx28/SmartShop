package com.backend.agent.domain;

import java.util.List;

/** Immutable command approved by the user; never reinterpreted by a model after approval. */
public record OperationDraft(Action action, Long activityId, String activityCode,
                             String tierName, Long registrationId, String displayLabel,
                             List<String> sourceRefs) {
    public enum Action { CREATE, CANCEL }
}
