package com.backend.agent.model;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import com.backend.agent.orchestration.RunBudget;
import com.backend.config.AiProviderProperties;
import com.backend.config.AgentRuntimeProperties;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.openai.api.OpenAiApi.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.client.DefaultResponseErrorHandler;

@Component
@Profile("!stub")
public class OpenAiCompatibleAgentModel implements AgentModel {
    private final OpenAiApi api;
    private final String model;
    private final AgentRuntimeProperties properties;
    private final ModelCallLimiter limiter;
    @org.springframework.beans.factory.annotation.Autowired
    public OpenAiCompatibleAgentModel(AiProviderProperties provider, AgentRuntimeProperties properties,
                                      Environment env, ModelCallLimiter limiter) {
        this.properties = properties;
        this.limiter = limiter;
        this.model = provider.getChat().getModel();
        String base = env.getProperty("app.agent.base-url", provider.getOpenaiCompatible().getBaseUrl())
                .replaceAll("/+$", "");
        // Spring AI M2 auto-executes tools recursively. Use its low-level API so our loop owns every step.
        String path = base.endsWith("/v1") ? "/chat/completions" : "/v1/chat/completions";
        String keyProperty = "dashscope".equalsIgnoreCase(provider.getProvider())
                ? "spring.ai.dashscope.api-key" : "spring.ai.openai.api-key";
        String key = env.getProperty("app.agent.api-key", env.getProperty(keyProperty, "dummy"));
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(properties.getTaskTimeoutSeconds()));
        this.api = new OpenAiApi(base, key, path, "/v1/embeddings",
                RestClient.builder().requestFactory(factory), WebClient.builder(), new DefaultResponseErrorHandler());
    }
    OpenAiCompatibleAgentModel(OpenAiApi api, String model, AgentRuntimeProperties properties) {
        this.api = api; this.model = model; this.properties = properties;
        this.limiter = new ModelCallLimiter(properties);
    }
    @Override
    public Reply complete(List<ChatCompletionMessage> messages, List<FunctionTool> tools, RunBudget budget) {
        budget.checkActive();
        int chars = messages.stream().mapToInt(m -> m.toString().length()).sum()
                + tools.stream().mapToInt(t -> t.toString().length()).sum();
        if (chars > properties.getMaxContextChars()) throw new RunBudget.Exhausted("任务上下文超过预算，请缩小问题范围");
        try (var permit = limiter.acquire(budget)) {
          int output = budget.reserve(chars, properties.getMaxOutputTokens());
          Long actual = null;
          try {
            var request = new ChatCompletionRequest(messages, model, null, null, null, null, output,
                    1, null, null, null, null, false, null, 0.2f, null, tools, "required", false, null);
            var response = api.chatCompletionEntity(request).getBody();
            if (response == null || response.choices() == null || response.choices().isEmpty())
                throw new IllegalStateException("模型未返回决策");
            if (response.usage() != null && response.usage().totalTokens() != null)
                actual = response.usage().totalTokens().longValue();
            budget.checkActive();
            var message = response.choices().getFirst().message();
            var calls = message.toolCalls() == null ? List.<Call>of() : message.toolCalls().stream()
                    .map(c -> new Call(c.id(), c.function().name(), c.function().arguments())).toList();
            return new Reply(message.content(), calls);
          } finally {
            budget.settle(chars, output, actual);
          }
        }
    }
}
