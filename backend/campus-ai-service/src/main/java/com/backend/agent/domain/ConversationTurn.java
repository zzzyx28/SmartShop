package com.backend.agent.domain;

public record ConversationTurn(String query, String answer, TaskPhase phase) {}
