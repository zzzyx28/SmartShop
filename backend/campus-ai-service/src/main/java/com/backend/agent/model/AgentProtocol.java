package com.backend.agent.model;

import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.api.OpenAiApi.*;
import org.springframework.ai.model.function.FunctionCallback;

public final class AgentProtocol {
    private AgentProtocol() {}
    public static FunctionTool tool(String name, String description, Class<?> input) {
        return new FunctionTool(new FunctionTool.Function(description, name,
                new BeanOutputConverter<>(input).getJsonSchema()));
    }
    public static FunctionTool tool(FunctionCallback callback) {
        return new FunctionTool(new FunctionTool.Function(callback.getDescription(), callback.getName(), callback.getInputTypeSchema()));
    }
    public static ChatCompletionMessage system(String text) {
        return new ChatCompletionMessage(text, ChatCompletionMessage.Role.SYSTEM);
    }
    public static ChatCompletionMessage user(String text) {
        return new ChatCompletionMessage(text, ChatCompletionMessage.Role.USER);
    }
    public static ChatCompletionMessage assistant(AgentModel.Reply reply) {
        var calls = reply.calls().stream().map(c -> new ChatCompletionMessage.ToolCall(c.id(), "function",
                new ChatCompletionMessage.ChatCompletionFunction(c.name(), c.arguments()))).toList();
        return new ChatCompletionMessage(reply.content(), ChatCompletionMessage.Role.ASSISTANT, null, null, calls, null);
    }
    public static ChatCompletionMessage observation(AgentModel.Call call, String json) {
        return new ChatCompletionMessage(json, ChatCompletionMessage.Role.TOOL, call.name(), call.id(), null, null);
    }
    public static String json(ObjectMapper mapper, Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalArgumentException("无法编码 Agent 上下文", e); }
    }
    public static com.fasterxml.jackson.databind.JsonNode toolResult(ObjectMapper mapper, String value)
            throws com.fasterxml.jackson.core.JsonProcessingException {
        var result = mapper.readTree(value);
        // Spring AI M2 JSON-encodes a Function<I,String> return value a second time.
        if (result != null && result.isTextual()) result = mapper.readTree(result.asText());
        if (result == null || !result.isObject() || !result.path("success").isBoolean())
            throw new IllegalArgumentException("工具返回缺少 success 状态");
        return result;
    }
}
