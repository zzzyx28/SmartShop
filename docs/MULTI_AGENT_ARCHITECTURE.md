# 动态 Supervisor 多 Agent 设计

本轮把固定的“关键词路由 → 专家并行 → Reviewer”改为 **模型决策 → 专家取证 → 观察结果 → 再决策**。项目重点是动态任务分解、证据反馈、多轮任务状态和可复现的消融实验。

## 1. 系统分工

```mermaid
flowchart TD
    U[用户问题 + 近期会话] --> S[Supervisor 原生工具决策]
    S -->|delegateTask / delegateParallel| E[活动 / 报名 / 政策专家]
    E --> T[Spring AI 函数工具 / VectorStore]
    T --> O[服务器记录 Observation]
    O --> F[专家提交结构化证据]
    F --> S
    S -->|askUser| W[等待用户补充]
    W -->|同一 conversationId 的下一轮| S
    S -->|finish| A[最终答复]
    S -->|proposeOperation| C[校验并冻结操作草案]
    C --> H[用户确认]
    H --> X[Java 执行器调用业务服务]
```

**Supervisor 决定做什么，Java 执行器负责动作是否合法以及如何执行。** 主链路没有关键词意图路由，也没有固定必经的 Reviewer。简单问候可以一个模型调用直接结束。

| 成员 | 能力 | 禁止能力 |
|---|---|---|
| Supervisor | 分解、并行委派、补查、澄清、总结、提出操作草案 | 直接访问业务写工具 |
| Activity Agent | 活动搜索、票档查询、活动统计 | 报名写入、继续委派 |
| Registration Agent | 查询本人报名、核对目标 | 报名写入、继续委派 |
| Policy Agent | 向量检索政策片段和文档来源 | 业务写入、继续委派 |

`TRANSACTION_EXECUTOR` 仍用于任务轨迹，但对应确定性的 Java 命令执行器。旧角色枚举保留用于历史数据读取。

## 2. 模型协议与显式循环

主 Agent 每轮必须返回一个原生工具调用，执行器读取工具名和参数，不解析自由文本计划：

- `delegateTask(agent, objective, contextTaskIds)`：委派一个专家。
- `delegateParallel(summary, tasks)`：并行执行至多三个独立子任务。
- `askUser(answer, evidenceRefs)`：提出具体问题，当前运行进入 `WAITING_USER`。
- `finish(answer, evidenceRefs)`：有足够证据时完成。
- `proposeOperation(answer, operation)`：生成具体报名/取消草案，等待确认。

专家也有显式工具循环：调用业务工具 → 接收真实 Observation → 继续查询或 `submitEvidence`。模型不能委派新的 Agent；层级固定为两层。

项目固定的 Spring AI 1.0.0-M2 会在高层 ChatModel 内部自动执行工具并递归调用模型，无法逐步核算和持久化决策。因此新运行时使用 **Spring AI `OpenAiApi` 低层单次 completion + FunctionCallback + BeanOutputConverter + VectorStore**：保留工具 schema、函数 Bean 和向量抽象，显式管理每次 completion。未升级整套依赖，也没有通过异常截断模型内部循环。

新运行时通过 OpenAI-compatible 协议调用支持工具的模型；DashScope 也使用其 compatible-mode 接口。旧 `AiController` 的 ChatClient/Advisors 路径保留，详见 [供应商配置](AI_PROVIDER_CONFIG.md)。

## 3. 结构化证据

```json
{
  "status": "PARTIAL",
  "summary": "查到通用取消规定，未覆盖该活动专属条款",
  "facts": [{"claim": "通用政策允许在截止时间前取消", "sourceRefs": ["source:run:uuid"]}],
  "missingInformation": ["该活动的具体截止时间"],
  "suggestedNextStep": "按活动名称定向检索",
  "observations": [{
    "sourceRef": "source:run:uuid",
    "tool": "searchPolicies",
    "input": {"query": "取消规定"},
    "success": true,
    "data": [{"documentId": "policy-1-0", "content": "原文片段", "metadata": {"title": "报名须知"}}],
    "message": "检索完成"
  }]
}
```

`observations` 完全由服务器记录，模型仅提交其余字段。来源 ID 由服务器分配；事实必须引用本轮或显式传入的上游成功来源。失败工具结果不能证明事实。无效 schema/引用允许修正一次。

这些校验能够发现伪造引用，不能自动证明每句话都被引用内容蕴含；答案忠实度仍需人工语义评测。

## 4. 动态任务图与多轮交互

任务按决策逐批追加，保存 `round`、`objective`、`dependsOn` 和结构化 `result`。依赖表示专家可以读取的已有任务，不能引用未出现的兄弟任务。执行器对每批独立任务并行执行。

例如“找周末摄影活动，比较取消限制”：主 Agent 可先并行查询活动与通用政策；观察到专属条款缺失后，再追加有针对性的政策查询。测试使用确定性的模型/工具录制结果验证这条路径；真实模型是否选择这条路径由评测记录。

运行保存两个会话快照：

- `history`：同一用户、同一会话最近四次终态运行的问题、回答和任务阶段。
- `contextTasks`：近期最多八个成功专家任务，含候选列表和真实来源。

因此“第二个”“改成下周”等新消息可以从已有候选和最新约束继续任务。上下文通过用户和会话组合查询，已存在的会话还校验所有者。旧的 regex `agent_memory` 不参与新链路的主决策。

阶段包括 `SEARCHING`、`WAITING_USER`、`READY_TO_CONFIRM`、`EXECUTING`、`FINISHED`。`WAITING_USER` 是当前 run 的终态；下一条用户消息创建新 run，沿用 `conversationId` 即可继续，无需增加一个易混淆的 resume API。

## 5. 写操作边界

Supervisor 提交 `OperationDraft` 后，`OperationDraftValidator` 使用真实工具数据核对目标：

- 创建报名：目标活动必须存在于活动查询来源，票档必须匹配；多票档未选择时要求补充。
- 取消报名：目标必须是本人仍有效的报名，且来自报名查询工具。
- 页面显示服务端根据真实数据生成的具体操作名称。
- 审批后直接调用 `AiService` 执行草案中的参数，不再让模型重新选择目标。
- 最终成功答复由业务回执形成；沿用 `agent:<runId>` 事务幂等。

在途业务命令不能通过取消聊天来回滚。重启时已处于 RUNNING 的事务不自动重放，返回核对提示。

## 6. 有界执行与恢复

| 配置 `app.agent.*` | 默认值 | 含义 |
|---|---:|---|
| `planning-mode` | `dynamic` | `static` / `single-pass` / `dynamic` |
| `max-supervisor-rounds` | 8 | 主决策轮数，包括无效决策修正 |
| `max-delegations` | 6 | 每 run 专家委派总数 |
| `max-expert-tool-calls` | 5 | 每个专家单次执行的查询次数 |
| `max-run-tokens` | 64000 | 并行共享的模型调用预算 |
| `max-output-tokens` | 1600 | 每次 completion 输出上限 |
| `max-context-chars` | 24000 | 单次请求上下文上限，含工具 schema |
| `task-timeout-seconds` | 25 | 一次 Supervisor 决策/专家执行超时 |
| `max-attempts` | 2 | 专家临时失败时最多尝试次数 |

token 预算在请求前按字符和输出上限保守预留，调用后按供应商 usage 结算；无 usage 的调用按预留值计费。并行任务共享同一预算。保守预估可能提前拒绝较大上下文；不声称等价于供应商账单额度。

同角色、同目标、同上下文的重复委派被拒绝并回馈主 Agent；改写措辞的循环由总轮数和调用预算终止。专家失败会作为 observation 的任务状态回到主 Agent，由其决定澄清、换路径或结束。

MongoDB 保存决策轮数、动态任务、结果与有序事件。单实例重启先恢复已持久化的 PENDING/RUNNING 只读任务，再继续下一轮决策。旧版协议的未完成运行提示重新发起；终态历史仍可读取。

当前仍是单 AI 实例运行时，没有分布式任务租约。此轮没有引入消息队列或工作流平台。

## 7. 页面与可观测性

SSE 增加 `SUPERVISOR_THINKING`、`TASKS_DELEGATED`、`DECISION_REJECTED`、`RUN_NEEDS_INPUT`。前端动态追加任务、展示决策轮数、上游依赖、证据摘要和待确认项。事件保存任务快照，避免后续状态修改历史记录。

只展示公开任务说明，不存储或展示模型思维链。模型调用数、token 用量与轮数保存于 run；Micrometer 记录运行结果和任务耗时。SSE 建连时前端拉取运行快照校准状态。

## 8. 消融实验与验证

三种模式使用相同模型、专家、业务数据、知识库、预算和操作审批机制：

| 模式 | 规划方式 | 取证后再委派 |
|---|---|---|
| `static` | 原 `IntentRouter` 固定路由，模型形成答复 | 否 |
| `single-pass` | 模型首次选择专家 | 否 |
| `dynamic` | 模型依据证据逐轮决策 | 是 |

静态模式是共享新专家实现的路由消融基线，不是旧版本完整性能复刻。对照重点是规划策略，不能用它声称新旧系统全部差异。

[50 个评测案例](evals/agent-cases.json)覆盖简单问候、实时查询、政策、跨域、多轮指代与边界。使用 [评测脚本](../scripts/evaluate_agents.py)：

```bash
# 服务进程分别设置 AGENT_PLANNING_MODE=static / single-pass / dynamic 并重启。
# 使用自己的测试用户 JWT 设置 CAMPUS_EVAL_TOKEN；不要把密钥写入报告。
python3 scripts/evaluate_agents.py --label static --output /tmp/agent-static.json
python3 scripts/evaluate_agents.py --label single-pass --output /tmp/agent-single-pass.json
python3 scripts/evaluate_agents.py --label dynamic --output /tmp/agent-dynamic.json
python3 scripts/evaluate_agents.py --compare /tmp/agent-static.json /tmp/agent-single-pass.json /tmp/agent-dynamic.json
```

脚本会校验报告标签与服务模式一致，记录回答、任务、调用数、token、P50/P95 与协议通过率。**协议通过率不等于任务准确率**；每题附人工 rubric 和空的 `humanScore`（人工填写 0/1 后，compare 才计算语义通过率）。语义正确率、忠实度、指代准确率必须根据固定数据快照人工评分后统计。脚本不会批准业务写操作，待确认草案会被拒绝以结束演示运行。

当前离线测试验证并行委派、观察后补查、跨轮候选继承、具体草案审批、来源校验、一次修正、循环终止、失败反馈、原生 HTTP 工具协议和预算结算。未把 mock 结果当成真实模型质量成绩。

## 9. 简历与面试主线

可以围绕三个具体问题讲解：

1. 如何把固定路由变成动态决策：原生调度工具 + 显式 observe/act 循环。
2. 如何让协作有依据：服务器记录 Observation，专家引用来源，主 Agent 根据缺失信息补查。
3. 如何证明复杂度值得：静态路由、单次规划、动态反馈的消融实验，同时报告效果与调用成本。

简历表达可写实现能力；评测提升数字应在真实模型实验完成后补充。
