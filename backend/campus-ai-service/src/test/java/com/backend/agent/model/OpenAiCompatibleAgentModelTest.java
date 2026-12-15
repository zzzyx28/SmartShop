package com.backend.agent.model;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import java.util.List;
import com.backend.agent.orchestration.RunBudget;
import com.backend.config.AgentRuntimeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.client.DefaultResponseErrorHandler;

class OpenAiCompatibleAgentModelTest {
    @Test void deepSeekRequestsPreserveToolChoiceAndDisableThinking() {
        var builder = RestClient.builder()
                .requestInterceptor(OpenAiCompatibleAgentModel.deepSeekToolMode(new ObjectMapper()));
        var server = MockRestServiceServer.bindTo(builder).build();
        String endpoint = "https://model.invalid/v1/chat/completions";
        server.expect(requestTo(endpoint))
                .andExpect(jsonPath("$.model").value("deepseek-flash"))
                .andExpect(jsonPath("$.tool_choice").value("required"))
                .andExpect(jsonPath("$.thinking.type").value("disabled"))
                .andRespond(withSuccess());

        builder.build().post().uri(endpoint).contentType(MediaType.APPLICATION_JSON)
                .body("""
                      {"model":"deepseek-flash","tool_choice":"required"}
                      """)
                .retrieve().toBodilessEntity();

        server.verify();
    }

    @Test void sendsNativeToolSchemaReturnsCallAndAccountsForUsageWithoutAutoExecutingIt() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var api = new OpenAiApi("https://model.invalid/v1", "test-key", "/chat/completions", "/embeddings",
                builder, WebClient.builder(), new DefaultResponseErrorHandler());
        var model = new OpenAiCompatibleAgentModel(api, "test-model", new AgentRuntimeProperties());
        server.expect(requestTo("https://model.invalid/v1/chat/completions"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.tool_choice").value("required"))
                .andExpect(jsonPath("$.parallel_tool_calls").value(false))
                .andExpect(jsonPath("$.tools[0].function.name").value("finish"))
                .andRespond(withSuccess("""
                    {"id":"response-1","object":"chat.completion","created":1,"model":"test-model",
                     "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                     "tool_calls":[{"id":"call-1","type":"function","function":{"name":"finish","arguments":"{\\"answer\\":\\"你好\\"}"}}]}}],
                     "usage":{"prompt_tokens":30,"completion_tokens":12,"total_tokens":42}}
                    """, MediaType.APPLICATION_JSON));
        var budget = new RunBudget(64000, 0);
        var reply = model.complete(List.of(AgentProtocol.user("你好")),
                List.of(AgentProtocol.tool("finish", "结束", Finish.class)), budget);
        assertEquals("finish", reply.calls().getFirst().name());
        assertEquals("{\"answer\":\"你好\"}", reply.calls().getFirst().arguments());
        assertEquals(42, budget.used()); assertEquals(1, budget.modelCalls()); server.verify();
    }
    public record Finish(String answer) {}
}
