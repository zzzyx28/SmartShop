package com.backend.config;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class AgentRuntimeInfoContributor implements InfoContributor {

    private static final int TOOL_COUNT = 11;

    private final AgentRuntimeProperties properties;
    private final AiProviderProperties aiProviderProperties;

    public AgentRuntimeInfoContributor(AgentRuntimeProperties properties,
                                       AiProviderProperties aiProviderProperties) {
        this.properties = properties;
        this.aiProviderProperties = aiProviderProperties;
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("agentRuntime", Map.of(
                "framework", "Spring AI native tool protocol + FunctionCallback + VectorStore",
                "deploymentBoundary", Map.of("supportedAiInstances", 1, "recoveryGranularity", "expert task replay",
                        "distributedTaskLeases", false, "providerBillingCap", false),
                "provider", Map.of(
                        "name", aiProviderProperties.getProvider(),
                        "chatModel", aiProviderProperties.getChat().getModel(),
                        "embeddingModel", aiProviderProperties.getEmbedding().getModel(),
                        "toolCallingEnabled", aiProviderProperties.isToolCallingEnabled(),
                        "openAiCompatibleBaseUrl", aiProviderProperties.getOpenaiCompatible().getBaseUrl()),
                "memory", Map.of(
                        "shortTerm", "user/conversation-scoped AgentRun history and candidate evidence",
                        "longTerm", "legacy chat: MongoDB agent_memory",
                        "window", 4),
                "rag", Map.of(
                        "retrieval", "explicit searchPolicies tool with document sources",
                        "vectorStore", "Redis Vector Store",
                        "topK", properties.getRagTopK(),
                        "similarityThreshold", properties.getRagSimilarityThreshold()),
                "toolCalling", Map.of(
                        "registeredTools", TOOL_COUNT,
                        "businessBoundary", "Spring beans wrapping ActivityDto, RegistrationDto, Dashboard and UserDto services"),
                "orchestration", Map.of(
                        "controlPlane", "LLM Supervisor + bounded observe/act loop + structured evidence",
                        "roles", 4,
                        "planningMode", properties.getPlanningMode().name(),
                        "maxSupervisorRounds", properties.getMaxSupervisorRounds(),
                        "maxDelegations", properties.getMaxDelegations(),
                        "maxRunTokens", properties.getMaxRunTokens(),
                        "parallelExecution", "Java 21 virtual threads",
                        "humanInTheLoop", "mandatory for registration writes",
                        "resilience", Map.of(
                                "taskTimeoutSeconds", properties.getTaskTimeoutSeconds(),
                                "runTimeoutSeconds", properties.getRunTimeoutSeconds(),
                                "approvalTtlSeconds", properties.getApprovalTtlSeconds(),
                                "maxConcurrentRuns", properties.getMaxConcurrentRuns(),
                                "maxConcurrentRunsPerUser", properties.getMaxConcurrentRunsPerUser(),
                                "maxConcurrentModelCalls", properties.getMaxConcurrentModelCalls(),
                                "maxAttempts", properties.getMaxAttempts(),
                                "circuitBreakerThreshold", properties.getCircuitBreakerThreshold()),
                        "observability", "MongoDB audit events + SSE timeline + Micrometer metrics")));
    }
}
