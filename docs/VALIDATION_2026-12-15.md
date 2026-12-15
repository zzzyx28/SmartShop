# 2026-12-15 演示版验证记录

本版用于简历和面试演示。验证在本地 Docker Compose 上执行，活动状态按 `Asia/Shanghai` 计算。

## 变更范围

- 重做学生、社团助手和管理员界面，增加公开项目导览、活动广场、独立 AI 助手页和执行轨迹。五个演示账号使用小明、小林等姓名。
- 演示活动覆盖 2026 年秋季至 2027 年春季。报名窗口统一由 Ticket 校验，界面结合活动阶段与票档余量展示状态。满员票档支持候补，释放名额后按队列顺序递补。
- 接入 DeepSeek 对话模型，增加按校园时区查询活动历史的工具。未知要求按已有工具、缺失信息和可用证据处理。功能扩展与面试讲解见[项目范围与面试说明](PROJECT_SCOPE_AND_INTERVIEW.md)。

## 本轮结果

| 检查 | 结果 |
| --- | --- |
| `mvn -B -f backend/pom.xml test` | 106 项通过，0 失败、0 错误、0 跳过，包含 26 项 MySQL Testcontainers 用例 |
| `npm --prefix frontend run lint` 和 `npm --prefix frontend run build` | 前端检查和生产构建通过 |
| `docker compose config --quiet` | Compose 配置解析通过 |
| 本地 Compose 冒烟 | `docker compose start --wait` 通过，Nginx 可访问登录、导览、活动及助手路由，五个演示账号可登录并返回对应姓名 |
| 活动接口与数据 | 本地现有库返回 13 场活动，核对 7 场代表性活动的阶段和票档余量，覆盖已结束、进行中、开放报名、全满候补、部分票档已满、未开报和手动关闭 |
| DeepSeek 实际请求 | `deepseek-flash` 完成「查询近一年的活动」，轨迹出现 `searchActivityHistory` 和 1 条成功引用，SSE 返回 `RUN_COMPLETED` |
| 发布检查 | 本轮修改的 Python、Shell 脚本通过语法检查，Git 差异通过空白检查，核对文档相对链接 |

后端用例分布为 AI 67 项、Ticket 31 项、Common 4 项、Security 4 项。10 场初始活动及候补演示见[演示数据](../data/README.md)。

## 验证范围

模型冒烟使用真实对话调用、向量替身和单 AI 实例。本轮复测覆盖表中场景，双实例摘除、Broker 恢复、容量压测和模型效果对照仍是独立实验。复测入口见[部署说明](DEPLOYMENT.md)。
