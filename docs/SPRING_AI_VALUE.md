# Spring AI 与动态 Agent 运行时

本项目的 Agent 技术重点是动态规划和证据反馈。Spring AI 提供模型协议、工具 schema、函数回调和向量检索；任务选择由 Supervisor 模型完成，动作执行与预算由 Java 管理。

## 新链路的具体落点

| 能力 | 实现 | 作用 |
|---|---|---|
| 原生 tool calling | Spring AI `OpenAiApi` | 一次调用返回一个动作，不解析自由文本计划 |
| 工具 schema | `BeanOutputConverter`、`FunctionCallbackContext` | 从 Java 类型与函数 Bean 生成协议 |
| 领域工具 | `AiToolsConfig` 的只读子集 | 专家复用已有业务查询，角色权限可验证 |
| RAG | `searchPolicies` + `VectorStore` | 显式检索原文、文档 ID 和元数据，并记录来源 |
| 专家输出 | `submitEvidence` 原生工具 | 返回事实、引用、缺失信息与后续建议 |
| 动态控制 | `SpringAiSupervisor`、`AgentOrchestrationService` | 并行委派、观察后补查、澄清与结束 |
| 多轮状态 | MongoDB `AgentRun` | 继承近期问答、候选与来源，不靠关键词摘要猜指代 |
| 调用核算 | `RunBudget` | 进程内逐次结算 usage，事件保存时同步用量；不保证崩溃前在途账目完整 |
| 资源控制 | `AgentRunAdmission`、`ModelCallLimiter` | 实例/用户执行名额与本地模型调用并发分开控制 |
| 取消与截止时间 | 根预算与独立尝试作用域 | 共享账本，隔离局部超时，取消后阻止继续启动工具循环 |

Spring AI 1.0.0-M2 的高层 ChatModel 会自动递归执行工具。新链路选择低层 API，使循环、次数和 Observation 均可由项目代码显式控制。旧 `AiController` 的 ChatClient、ChatMemory Advisor 与 QuestionAnswerAdvisor 保留为兼容路径，不能混同于新链路的核心实现。

## 面试可讲的取舍

1. 模型负责动态选择动作，Java 校验角色、来源和预算；避免把静态路由包装成主 Agent。
2. 记录真实工具 Observation，再允许模型解释；来源校验可以发现伪造引用，语义忠实度另做评测。
3. 专家只有两层，固定角色和受限工具；复杂度集中在反馈与重新规划。
4. 写操作以有有效期的具体草案确认，之后由 Java 执行；回答成功依据业务回执。
5. 使用静态路由、单次模型规划、动态反馈三种消融模式，同时观察质量和调用成本。

实现、限制与实验说明见 [多 Agent 设计](MULTI_AGENT_ARCHITECTURE.md)，项目定位和面试范围见 [项目范围](PROJECT_SCOPE_AND_INTERVIEW.md)。运行时为单实例、专家任务级恢复；真实模型效果数字应在固定数据快照的评测完成后填写，离线 mock 测试不代表语义准确率。
