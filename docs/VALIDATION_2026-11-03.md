# 本轮范围与 Agent 修复验证

验证日期：2026-11-03（Asia/Shanghai）。本记录针对工作区本轮变更，不替代生产验收或真实模型效果评测。

## 已执行

| 检查 | 结果 |
|---|---|
| `mvn -f backend/pom.xml test -q` | 79 项中 72 项通过，7 项跳过，0 失败、0 错误 |
| `npm --prefix frontend run lint` | 通过 |
| `npm --prefix frontend run build` | 通过 |
| `docker compose config --quiet` | 通过；仅配置解析，不需要运行中的 Docker daemon |
| `git diff --check` | 通过 |
| 本轮修改文档的相对链接检查 | 通过 |

后端报告分布：AI 服务 60 项通过、Common 4 项通过、Security 4 项通过、Ticket 4 项通过与 7 项跳过。AI 服务数量包含其原有非 Agent 测试。

本轮新增 20 项测试，覆盖：取消与草案校验竞争、无引用事实答复、任意直接答复绕过、实例与用户准入、幂等重放、取消中断、全阶段截止时间、草案过期与重启清理、过期读取/命令恢复、恢复积压背压、持久化失败释放名额、跨会话操作键冲突、共享账本的独立取消作用域、模型并发等待中断和迟到工具结果。

## 未验证及原因

- Docker daemon 未运行，`RegistrationDatabaseTest` 的 7 项 MySQL Testcontainers 用例按配置跳过；本轮没有重新证明数据库竞争、库存与事务回滚路径。
- 未启动完整 Compose 环境，没有重新运行 `smoke_cloud.py`、双实例故障演示、Broker 恢复或报名压测。已有 `PERFORMANCE_REPORT.md` 保留为历史实验记录。
- 没有调用真实模型供应商，未填写任务语义分数、忠实度、真实模型延迟或 token 成本对照。
- AI 多实例调度、外部供应商停止计费、端到端 exactly-once 均不属于本轮保证。

## 后续复测入口

Docker 可用后运行完整后端测试，再按 `DEPLOYMENT.md` 启动并完成冒烟、User/Ticket 多实例和消息恢复验证。真实模型实验需移除 `stub`，记录模型、数据快照、预算、人工评分及失败案例；现有三模式只比较规划策略，单 Agent 基线仍需另行实现。

项目范围和简历/面试口径以 [PROJECT_SCOPE_AND_INTERVIEW.md](PROJECT_SCOPE_AND_INTERVIEW.md) 为准。
