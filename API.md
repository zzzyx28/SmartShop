# CampusClub 后端 API 文档

基础路径：`/api`（除 AI 流式接口外，均需 JWT `token` 请求头，公开接口除外）

## 活动 Activity

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/activity/list` | 活动列表（含票档） |
| GET | `/activity/{id}` | 活动详情 |
| GET | `/activity/ticket/{ticketCode}` | 按票种编码查活动 |
| GET | `/activity/search` | 搜索；参数：`activityType`, `venue`, `startTime`, `endTime` |
| GET | `/activity/club/{clubName}` | 按社团名列表 |
| POST | `/activity` | 新增活动（含 `tierList`） |
| PUT | `/activity/{id}` | 更新活动；存在候补时只允许改活动字段和状态，禁止改票档或名额 |
| DELETE | `/activity/{id}` | 删除活动；存在报名或候补时拒绝 |

### Activity 字段

`activityCode`, `title`, `clubName`, `activityType`, `description`, `venue`, `registrationStart`, `eventStart`, `eventEnd`, `posterUrl`, `status`, `phase`, `tierList[]`

`status` 是管理员的报名开关，`1` 按时间开放，`0` 手动关闭。`phase` 是服务端按 `Asia/Shanghai` 与时间窗口计算的当前状态。`SCHEDULED` 未开始报名、`OPEN` 正在报名、`CLOSED` 手动关闭、`IN_PROGRESS` 进行中、`STARTED` 已开始且无结束时间、`ENDED` 已结束。满员按票档余量判断。只有 `OPEN` 阶段可以新报名、入候补和自动递补。

### TicketTier 字段

`ticketCode`, `tierName`, `price`, `originalPrice`, `capacity`, `isDefault`

## 报名 Registration

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/registration/{id}` | 报名记录 |
| GET | `/registration/{id}/detail` | 报名详情（含活动信息） |
| GET | `/registration/user/{userId}` | 用户报名列表 |
| GET | `/registration/user/{userId}/detail` | 用户报名详情列表 |
| GET | `/registration/activity/{activityId}` | 活动下报名列表 |
| POST | `/registration` | 创建报名；body: `{ userId, activityId, tierName? }` |
| PUT | `/registration/{id}/cancel` | 取消报名 |
| PUT | `/registration/{id}/complete` | 标记已参加 |
| GET | `/registration/admin/list` | 全部报名（管理） |

### RegistrationDetail 字段

`registrationId`, `ticketCode`, `tierName`, `ticketCount`, `unitPrice`, `totalPrice`, `status`, `activityTitle`, `clubName`, `activityType`, `venue`, `registrationStart`, `eventStart`, `eventEnd`, 及用户信息

状态：`1` 已报名，`2` 已取消，`3` 已参加

## 候补 Waitlist

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/waitlist` | 加入候补；body: `{ activityId, tierId }`；返回 `id`、`status`、`registrationId`、`position` |
| GET | `/waitlist/mine` | 当前用户的候补列表，含近似排位 `position` |
| PUT | `/waitlist/{id}/cancel` | 退出候补；只能操作本人记录 |

`WAITING` 表示候补中，`PROMOTED` 表示已递补，`CANCELLED` 表示已退出，`INVALID` 表示已失效。名额释放后，后台按票档内入队顺序自动递补，结果可通过候补列表查询。活动关闭时暂停递补，重开后继续。同一票档重复入队和重复退出按幂等处理。排位是查询时的近似值。

## 仪表盘

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/dashboard/overview` | 返回 `todayActivities`, `todayRegistrations`, `activeUsers`, `serviceTickets`, `dates`, `dailyActivities`, `dailyRegistrations` |

## 多 Agent 编排（推荐）

所有接口均需 JWT。运行记录按当前登录用户隔离，客户端不能通过参数冒充其他用户。

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/agent-runs` | 创建持久化运行；请求头支持 `Idempotency-Key` |
| GET | `/agent-runs/{runId}` | 获取动态任务图、结构化证据、规划轮数、用量与最终结果 |
| GET | `/agent-runs/{runId}/events` | SSE 事件流；支持 `after` 和 `Last-Event-ID` 断点续传 |
| POST | `/agent-runs/{runId}/approval` | 批准或拒绝写操作；body: `{ "approved": true }` |
| POST | `/agent-runs/{runId}/cancel` | 取消尚未结束的运行 |
| GET | `/agent-runs` | 当前用户最近 20 条运行 |

创建示例：

```http
POST /api/agent-runs
token: <jwt>
Idempotency-Key: 1c84fdf0-2c9c-4ad5-82a1-b45909d38b63
Content-Type: application/json

{
  "message": "最近有什么讲座，报名后最晚什么时候可以取消？",
  "conversationId": "3d524ccb-1ee9-4e75-bef5-e5957c74981c"
}
```

关键运行状态：`QUEUED` → `RUNNING`，随后可进入 `WAITING_USER`（当前 run 结束，下一轮沿用会话）、`WAITING_APPROVAL`（具体操作草案），或 `COMPLETED` / `PARTIALLY_COMPLETED` / `FAILED` / `CANCELLED`。

运行包含 `planningMode`、`phase`、`supervisorRound`、`modelCalls`、`tokensUsed`、`operation`、`history`、`contextTasks`，以及读取/命令提交的 `executionDeadline`、草案有效期 `operationExpiresAt`。`operation` 参数由服务端校验并冻结，批准接口只执行该草案。默认草案 300 秒过期；过期确认返回 409，并将草案取消。进入 `EXECUTING` 后取消接口返回冲突，不承诺回滚在途业务命令。

`Idempotency-Key` 重复且问题或显式会话不同时返回 409。实例/用户执行并发已满时，创建或批准返回 429，含 `Retry-After: 2`；新运行拒绝前不落库，批准被拒绝时保留待确认状态。幂等读取不占新名额。默认读取/规划阶段 120 秒截止，重启不续期；取消向在途专家传播，但不保证供应商停止计费。

事实型 `finish` 要求非空成功来源；无证据的结束答复由服务端固定模板产生。这不等同于逐句语义校验。运行时仍限定一个 AI 实例，恢复粒度为专家任务，SSE 历史保留有数量上限，客户端应以运行快照校准。

关键事件：`RUN_CREATED`、`PLAN_STARTED`、`SUPERVISOR_THINKING`、`TASKS_DELEGATED`、`TASK_STARTED`、`TASK_COMPLETED`、`TASK_FAILED`、`DECISION_REJECTED`、`RUN_NEEDS_INPUT`、`APPROVAL_REQUIRED`、`APPROVAL_GRANTED`、`RUN_COMPLETED`。

## 单 Agent 对话（兼容接口）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/ai/generateStreamAsString` | SSE 流式对话；参数：`message`, `conversationId`, `userId` |

新前端默认使用 `/agent-runs`。该接口保留用于兼容旧客户端，其上下文、工具执行与预算不同，不能直接作为新运行时的公平单 Agent 对照基线。

## 认证 / 用户 / 会话 / 知识库

与重构前一致，路径未变：

- `/auth/login`, `/auth/register`, `/auth/forgot-password` 等
- `/user/**`
- `/conversation/**`
- `/knowledge/**`
- `/prompt/**`
- `/admin/**`
- `/log/**`

## 数据库

- MySQL 库名：`campusclub`
- MongoDB：`mongodb://localhost:27017/campusclub`

## Spring Cloud 调用约定

所有原 `/api/**` 路径由 Gateway 保持兼容。报名创建及取消接受 `Idempotency-Key`（1–160 字符）；未传时旧客户端仍可调用，但无法在网络超时后主动复用原键。查询 `/api/registration/operations/{key}` 可核对当前用户的提交结果；同键不同参数返回 HTTP 409。

`/internal/**` 是服务私有契约，Gateway 固定返回 404。内部请求必须携带 30 秒有效的服务身份令牌；用户、票务和 AI 服务还会检查调用方、受众、资源归属与角色。AI 写请求额外要求审批声明和 `agent:<runId>` 操作键一致。

管理员通知接口：

- `GET /api/admin/notifications`：查看异步通知状态。
- `POST /api/admin/notifications/{eventId}/retry?confirmed=true`：核对邮件供应商后补发 `FAILED` 或 `UNCERTAIN` 任务。

Agent SSE 仍使用 `GET /api/agent-runs/{runId}/events`，支持 `Last-Event-ID` 或 `after` 恢复。Gateway 为该路由关闭响应超时，Nginx 关闭响应缓冲。
