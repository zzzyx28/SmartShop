# CampusClub：校园活动报名微服务与 AI 助手

基于 **Spring Cloud Alibaba、Spring AI 与 RAG** 的 Java 后端实践项目。业务主线是活动报名的事务一致性、跨服务调用治理和可靠通知；AI 扩展采用 LLM Supervisor 动态委派专家、依据证据补查，并由 Java 执行器约束预算、权限和审批后的业务命令。

**项目范围：User / Ticket 微服务支持多实例演示，AI 编排限定单实例；部署以单机 Docker Compose 验证为主。** 分布式能力涉及共享限流、服务发现与负载均衡、Outbox/Inbox 最终一致性和业务幂等。Agent 角色并行运行在同一个 AI 服务内。项目定位、简历表述、面试追问及生产化差距统一见 [项目范围与面试说明](docs/PROJECT_SCOPE_AND_INTERVIEW.md)。


## 项目概述

CampusClub 面向校内社团活动与票务场景：讲座、比赛、招新、志愿等。核心业务为 **活动（Activity）**、**票档（TicketTier）** 与 **报名（Registration）**；静态政策通过 RAG 知识库检索，实时数据通过 AI 工具访问 MySQL。

## 微服务架构

```text
Browser → Spring Cloud Gateway → User / Ticket / AI
                                ↘ Nacos、Redis、RocketMQ
Ticket：活动 + 票档库存 + 报名（单一本地事务）
AI：会话 + 知识库 + 多 Agent（单实例）
```

后端是 Maven 多模块工程，使用 Spring Boot 3.5.3、Spring Cloud 2025.0.0 和 Spring Cloud Alibaba 2025.0.0.0。服务边界、报名时序、安全与故障处理见 [Spring Cloud 架构说明](docs/SPRING_CLOUD_ARCHITECTURE.md)。

## 快速开始（本地运行）

```bash
./scripts/cloud-up.sh
```

启动后可直接打开[项目导览](http://localhost:8088/showcase)，或从[登录页](http://localhost:8088/login)选择学生、社团助手或管理员。默认模型与邮件使用本地替身，真实供应商配置、监控、双实例和故障演示见[部署说明](docs/DEPLOYMENT.md)。

核心验证：

```bash
mvn -f backend/pom.xml test
npm --prefix frontend run lint
npm --prefix frontend run build
docker compose -f docker-compose.yml -f deploy/compose-test.yml up -d
python3 scripts/smoke_cloud.py
```

三种角色的账号和活动场景见[演示数据](data/README.md)。本版检查结果见 [2026-12-15 验证记录](docs/VALIDATION_2026-12-15.md)。

## 核心能力

### 多 Agent 核心能力

- **动态 Supervisor**：模型选择委派、并行委派、澄清、结束或操作草案，主链路不再使用关键词路由和固定 Reviewer。
- **证据反馈循环**：专家返回结构化事实、缺失信息与建议；Supervisor 可根据结果追加针对性查询。
- **真实工具来源**：事实型 `finish` 必须引用成功来源；无证据时仅返回服务端固定说明。引用校验不等同于语义正确性保证。
- **多轮任务状态**：按用户与会话保存近期问答和候选证据，支持“第二个”“改成下周”等指代与约束更新。
- **具体操作审批**：冻结活动、票档或报名目标；草案有有效期，确认后 Java 执行器直接提交命令，结果依据业务回执。
- **有界执行**：限制实例/用户执行并发、模型在途调用、运行截止时间、轮数及 token；并行共享预算，取消和超时向专家作用域传播。
- **可观测轨迹**：SSE 动态展示任务与证据缺口，MongoDB 保存事件快照、调用次数和用量。
- **可复现实验**：静态路由、模型单次规划和动态反馈三种模式，共用专家实现；附 50 个案例与评测脚本。

实现细节、配置、测试边界与面试主线见 [多 Agent 架构说明](docs/MULTI_AGENT_ARCHITECTURE.md)。AI 运行时仍限定单实例；真实模型效果需要独立评测。

### 用户端

- 在活动广场查看报名时间、活动状态和各票档余量，直接报名或加入候补
- 在 AI 助手中查询活动与政策，查看工具轨迹，确认报名或取消草案，也可转人工
- 在个人中心查看报名、候补和历史会话，名额释放后按入队顺序自动递补

### 社团助手端
- 会话列表与回复
- 查看用户报名并协助取消

### 管理端
- 活动/票档 CRUD、报名管理
- 知识库、提示词、账号、日志
- 仪表盘：今日活动/报名趋势

## AI 工具（12 个）

| 分类 | 工具 | 说明 |
|------|------|------|
| 活动 | `listUpcomingActivities` | 即将开放报名/开始的活动 |
| 活动 | `searchActivities` | 按类型、地点、日期搜索 |
| 活动 | `searchActivityHistory` | 按活动开始日期查近一年、近一个月、今年或指定区间，返回总数和分页摘要 |
| 活动 | `getActivityByTicketCode` | 按票种编码查活动 |
| 活动 | `getActivitiesByClub` | 按主办社团筛选 |
| 报名 | `getRegistrationDetail` | 报名详情 |
| 报名 | `getMyRegistrations` | 查询本人有效报名 |
| 报名 | `createRegistration` | 创建报名 |
| 报名 | `cancelRegistration` | 取消报名 |
| 统计 | `getDashboardOverview` | 仪表盘概览与趋势 |
| 统计 | `getActivityStats` | 活动报名统计 |
| 用户 | `getCurrentUserProfile` | 当前登录用户个人信息与权益 |

## Agent 团队

| Agent | 职责 | 工具边界 |
|---|---|---|
| Supervisor | 动态规划、补查、澄清、最终答复 | 仅调度工具 |
| Activity Agent | 活动、票档与统计核验 | 活动与统计读取 |
| Registration Agent | 本人报名与操作目标核验 | 报名读取 |
| Policy Agent | 政策检索与来源证据 | VectorStore 检索 |

写操作由审批后的 Java 命令执行器完成。旧角色枚举为历史数据兼容保留。

## 对话演示

1. 「周末有哪些活动，取消限制是什么？」→ 主 Agent 可并行取证，依据缺失项定向补查。
2. 「推荐两个活动」→「第二个，帮我报名」→ 继承候选、生成具体草案、用户确认后执行。
3. 「帮我报名」→ 先澄清目标，不创建空泛的批准请求。
4. 「你好，你能做什么？」→ Supervisor 直接回答，无固定专家或 Reviewer。
5. 「查询近一年的活动」→ 活动专家按校园时区查询活动开始日期，返回总数与分页结果。

默认 `stub` profile 是明确标记的接口替身，不用于衡量真实动态规划能力。真实工具模型配置见 [供应商说明](docs/AI_PROVIDER_CONFIG.md)。现有三个评测模式比较规划策略，尚未完成相同条件下单 Agent 与多 Agent 的效果对照。

## 技术栈

- **后端**：Spring Cloud Alibaba、Gateway、Nacos、Sentinel、OpenFeign、RocketMQ、Spring Boot 3.5、Java 21 Virtual Threads、MyBatis-Plus、Spring AI、MongoDB、Redis Vector Store、Micrometer/OTLP
- **前端**：Vue 3、Element Plus、Pinia、ECharts

详细 API 见 [API.md](./API.md)。

Spring AI 架构价值与技术选型说明见 [docs/SPRING_AI_VALUE.md](docs/SPRING_AI_VALUE.md)，模型供应商切换配置见 [docs/AI_PROVIDER_CONFIG.md](docs/AI_PROVIDER_CONFIG.md)。

## 部署（可选）

Docker Compose、Nacos 配置、监控、扩容与故障演示见 [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)。

## Test plan（手工验证）

- [ ] 三角色登录后分别进入 `/user`、`/service`、`/admin`
- [ ] 未登录访问 `/api/admin/user/list` 返回 401
- [ ] 普通用户无法查看他人报名列表
- [ ] AI 任务 SSE 事件流正常（动态规划需支持工具的真实模型）
- [ ] 组合问题动态出现专家任务，证据不足时可追加补查
- [ ] 报名/取消请求停在审批门禁；拒绝后数据库不发生变化
- [ ] 模拟单个 Agent 超时后运行以 `PARTIALLY_COMPLETED` 降级完成
- [ ] 管理端新增知识库后 AI 能检索到新内容
- [ ] 重复报名同一活动被拒绝
- [ ] 按当前环境运行后端测试、前端 lint 与构建
