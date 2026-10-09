# ResumeAI

面向求职场景的全栈简历分析项目。主链路：登录 → PDF 上传 → RabbitMQ 异步解析 → Redis 缓存 → JD 匹配与 RAG 增强 → 模拟面试 SSE。

## 技术栈

- Spring Boot 3、Java 17、MyBatis、MySQL、Flyway、JWT
- RabbitMQ + Transactional Outbox：可靠投递简历解析任务
- Redis Cache-Aside：简历详情查询加速
- LangChain4j、Ollama `bge-m3`、Qdrant：岗位知识检索
- DeepSeek + Resilience4j：简历优化与可观测降级
- Vue 3、TypeScript、Element Plus、SSE、Prometheus、Docker、Nginx HTTPS

## 本地启动

后端由业务服务 `career-service`（8080）和 AI 服务 `career-ai-service`（8081）组成，两者都必须配置同一个至少 32 位的 `AI_INTERNAL_TOKEN`，缺少时启动即失败。推荐用受控脚本一起启动、检查和停止：

```powershell
docker compose up -d
.\scripts\run-two-service-local.ps1 -Action Start -InternalToken "请替换为至少32位随机值"
.\scripts\run-two-service-local.ps1 -Action Status
Set-Location frontend; npm install; npm run dev
# 结束时：
.\scripts\run-two-service-local.ps1 -Action Stop
```

加 `-WithWorker` 时额外在 8082 启动简历解析 Worker（与生产 `resume-worker` 角色一致：不提供 `/api`，只消费解析队列），业务服务不再消费；`Status`、`Stop` 会一并处理。服务运行时，`.\scripts\e2e-resume-smoke.ps1` 一键回归“注册 → 上传 → 异步解析 → 异步 AI 分析 → 请求 ID 跨服务追踪”，结束时自动删除测试用户、简历、文件与缓存键。脚本默认让 AI 服务使用 `local-demo` 模型并关闭 RAG。需要真实 DeepSeek 或 RAG 时，手动启动两个制品（从 `backend` 目录执行，以便读取项目根目录 `.env`）：

```powershell
Set-Location backend
mvn -DskipTests package
$env:AI_INTERNAL_TOKEN = "请替换为至少32位随机值"
java -jar career-ai-service-app/target/career-ai-service-app-0.0.1-SNAPSHOT.jar
# 另开终端，沿用相同令牌：
$env:AI_SERVICE_BASE_URL = "http://localhost:8081"
java -jar career-service-app/target/career-service-app-0.0.1-SNAPSHOT.jar
```

需要真实 RAG 时，用 `docker compose --profile rag up -d` 额外启动常驻的 Qdrant 与 Ollama（Ollama 镜像约 4.9 GB，`bge-m3` 模型约 1.2 GB），语义召回评测见 [RAG 文档](docs/rag-design-and-usage.md#真实模型语义评测)。

服务依赖、环境变量和生产部署见 [部署文档](docs/production-deployment.md)。首次启动由 Flyway 自动迁移数据库。模块划分见[两服务阶段二完善方案](docs/microservices-phase2-plan.md)。

## 本地开发 MCP

项目已内置只读开发 MCP，配置文件为 `.mcp.json`，用于让 Claude Code 读取项目代码、查看 Docker 状态和检索本地日志。首次使用先构建 MCP：

```powershell
Set-Location tools\resumeai-dev-mcp
.\build.ps1
```

重新打开 Claude Code 后即可加载 `resumeai-dev`。`.mcp.json` 使用相对路径，需要在项目根目录（`careerpilot-agent`）启动 Claude Code，换机器无需修改。MCP 默认只访问当前项目目录，不执行任意 Shell 或任意 SQL；数据库工具需要额外通过环境变量提供测试库连接信息。

## 文档入口

- [Agent 学习路线（项目实现与业界资料对照）](docs/agent-learning-roadmap.md)
- [RAG 切片、知识库导入与验证方案](docs/rag-design-and-usage.md)
- [业务逻辑](docs/business-logic.md)
- [接口文档](docs/api-reference.md)
- [项目讲解与面试准备](docs/resumeai-project-guide.md)
- [面试项目完整讲解](docs/interview-project-guide.md)
- [架构说明](docs/architecture.md)
- [面试展示版收敛方案](docs/interview-edition-simplification-plan.md)

旧 Agent 试验材料仅保留为历史记录，位于 `docs/archive/agent-experiment/`，不代表当前功能。
