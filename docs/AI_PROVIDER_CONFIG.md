# 模型与规划模式配置

## 动态 Agent 运行时

新链路使用 Spring AI `OpenAiApi` 单次同步 completion，显式驱动主 Agent 和专家工具循环。模型需要支持原生 tool calling，`app.ai.tool-calling-enabled` 必须为 true（默认已开启）。SSE 发送任务事件，模型 completion 本身不使用流式工具参数解析。

Supervisor 和专家共用 `AI_CHAT_MODEL`。工具 schema 来自 Spring AI `BeanOutputConverter` 与现有 Function Bean，政策检索复用 VectorStore。模型不会直接获得报名写工具。

### DashScope

服务环境或 Docker `.env`：

```dotenv
AI_PROFILES=demo
AI_PROVIDER=dashscope
DASHSCOPE_ENABLED=true
OPENAI_ENABLED=false
AI_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode
AI_CHAT_MODEL=qwen-plus
AGENT_PLANNING_MODE=dynamic
```

另外配置自己的 `DASHSCOPE_API_KEY`。新 Agent 通过 DashScope compatible-mode 调用聊天模型；原生 starter 仍服务于原有 ChatClient 和 embedding 配置。

### OpenAI-compatible

```dotenv
AI_PROFILES=demo
AI_PROVIDER=openai-compatible
DASHSCOPE_ENABLED=false
OPENAI_ENABLED=true
AI_BASE_URL=https://your-model-gateway.example/compatible-mode
AI_CHAT_MODEL=your-tool-capable-model
AGENT_PLANNING_MODE=dynamic
```

另外配置自己的 `OPENAI_COMPATIBLE_API_KEY` 与可用的 embedding 模型。新 Agent 的低层客户端支持 base URL 带 `/v1` 或不带：前者追加 `/chat/completions`，后者追加 `/v1/chat/completions`。原有 embedding/ChatClient 的路径配置仍须与供应商一致。

需要给新 Agent 单独配置网关时，可在服务环境提供 Spring 属性 `app.agent.base-url`、`app.agent.api-key`（环境变量形式为 `APP_AGENT_BASE_URL`、`APP_AGENT_API_KEY`）。默认复用现有 base URL 和相应供应商密钥。密钥不出现在运行轨迹或评测报告里。

### DeepSeek Flash 本地演示

在本地 `.env` 设置以下变量，并用自己的 DeepSeek 密钥填写 `OPENAI_COMPATIBLE_API_KEY`。

```dotenv
AI_PROFILES=demo,stub-embeddings
AI_PROVIDER=deepseek
DASHSCOPE_ENABLED=false
OPENAI_ENABLED=true
OPENAI_EMBEDDING_ENABLED=false
AI_BASE_URL=https://api.deepseek.com
AI_CHAT_MODEL=deepseek-flash
AI_EMBEDDING_MODEL=stub-8d
AGENT_PLANNING_MODE=dynamic
```

校园助手的多 Agent 链路使用真实 DeepSeek 聊天模型。该链路使用非思考模式，兼容现有 Spring AI 的多轮工具消息。`stub-embeddings` 仅为本地知识库保留演示向量。语义检索需要单独配置 embedding 模型和对应维度的索引。

## 本地替身

默认 `AI_PROFILES=demo,stub` 使用 `StubSupervisor` 与 `StubAgentWorker`。它们验证接口、事件、业务读取和页面交互，结果明确带替身标记，不模拟真实模型的语义规划质量。切换真实模型必须移除 `stub`。

## 三种规划模式

`AGENT_PLANNING_MODE=static|single-pass|dynamic` 会透传到 Compose AI 服务。修改 `.env` 后重建/重新创建 AI 容器，使环境变量生效。

- `static`：原关键词路由选专家，之后只允许澄清、形成答复或操作草案。
- `single-pass`：模型首轮选专家，观察结果后不再委派。
- `dynamic`：主 Agent 可根据已有证据继续定向补查。

三种模式共用模型、专家、工具、预算与审批逻辑。`AgentRun.planningMode` 和 `/actuator/info` 记录模式；评测脚本校验标签，避免错把静态运行记为动态结果。

## 兼容聊天入口

`/api/ai/generateStreamAsString` 仍采用 ChatClient、ChatMemory Advisor、QuestionAnswerAdvisor 和流式生成。旧配置中的 `tool-calling-enabled=false` 只适合该兼容入口的无工具演示，新动态 Agent 需要启用工具。旧聊天的可编辑提示词不控制新 Supervisor；新角色与调度协议集中在 `SpringAiSupervisor` / `SpringAiAgentWorker`。
