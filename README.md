# CampusClub：动态多 Agent 校园活动平台

基于 **Spring Cloud Alibaba、Spring AI 与 RAG** 的微服务项目。Agent 核心采用 LLM Supervisor：通过原生工具调用动态拆解任务、并行调度领域专家，依据结构化证据继续补查、向用户澄清或形成答复。Java 执行器负责动作校验、预算和状态持久化。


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

启动后访问前端 `http://localhost:8088`。默认模型与邮件均为明确标记的本地替身，无需外部密钥；真实供应商配置、监控、双实例和故障演示见 [部署说明](docs/DEPLOYMENT.md)。

核心验证：

```bash
mvn -f backend/pom.xml test
npm --prefix frontend run lint
npm --prefix frontend run build
docker compose -f docker-compose.yml -f deploy/compose-test.yml up -d
python3 scripts/smoke_cloud.py
```

演示账号见 [data/README.md](data/README.md)。三个新数据库独立初始化，原 `campusclub` 数据库保持不变。

## 核心能力

### 多 Agent 核心能力

- **动态 Supervisor**：模型选择委派、并行委派、澄清、结束或操作草案，主链路不再使用关键词路由和固定 Reviewer。
- **证据反馈循环**：专家返回结构化事实、缺失信息与建议；Supervisor 可根据结果追加针对性查询。
- **真实工具来源**：服务器记录 Observation 并分配来源 ID；模型事实引用必须对应成功来源。
- **多轮任务状态**：按用户与会话保存近期问答和候选证据，支持“第二个”“改成下周”等指代与约束更新。
- **具体操作审批**：冻结活动、票档或报名目标；确认后 Java 执行器直接提交命令，结果依据业务回执。
- **有界执行**：限制轮数、委派、工具调用、上下文和 token；并行共享预算，重复委派进入修正或终止路径。
- **可观测轨迹**：SSE 动态展示任务与证据缺口，MongoDB 保存事件快照、调用次数和用量。
- **可复现实验**：静态路由、模型单次规划和动态反馈三种模式，共用专家实现；附 50 个案例与评测脚本。

实现细节、配置、测试边界与面试主线见 [多 Agent 架构说明](docs/MULTI_AGENT_ARCHITECTURE.md)。AI 运行时仍限定单实例；真实模型效果需要独立评测。

### 用户端
- 与 AI 社团助手对话：查活动、报名、取消、政策问答
- 转人工社团助手
- 个人中心查看报名与历史会话

### 社团助手端
- 会话列表与回复
- 查看用户报名并协助取消

### 管理端
- 活动/票档 CRUD、报名管理
- 知识库、提示词、账号、日志
- 仪表盘：今日活动/报名趋势

## AI 工具（11 个）

| 分类 | 工具 | 说明 |
|------|------|------|
| 活动 | `listUpcomingActivities` | 即将开放报名/开始的活动 |
| 活动 | `searchActivities` | 按类型、地点、日期搜索 |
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

默认 `stub` profile 是明确标记的接口替身，不用于演示或衡量真实动态规划能力。真实工具模型配置见 [供应商说明](docs/AI_PROVIDER_CONFIG.md)。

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
