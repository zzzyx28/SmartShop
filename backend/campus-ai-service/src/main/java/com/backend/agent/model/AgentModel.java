package com.backend.agent.model;

import java.util.List;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionMessage;
import org.springframework.ai.openai.api.OpenAiApi.FunctionTool;
import com.backend.agent.orchestration.RunBudget;

/** One native tool-calling completion, with no hidden SDK execution or recursive model calls. */
public interface AgentModel {
    Reply complete(List<ChatCompletionMessage> messages, List<FunctionTool> tools, RunBudget budget);
    record Call(String id, String name, String arguments) {}
    record Reply(String content, List<Call> calls) {}
}
