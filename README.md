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

```powershell
docker compose up -d
Set-Location backend; mvn spring-boot:run
Set-Location ../frontend; npm install; npm run dev
```

服务依赖、环境变量和生产部署见 [部署文档](docs/production-deployment.md)。首次启动由 Flyway 自动迁移数据库。

## 文档入口

- [业务逻辑](docs/business-logic.md)
- [接口文档](docs/api-reference.md)
- [项目讲解与面试准备](docs/resumeai-project-guide.md)
- [面试项目完整讲解](docs/interview-project-guide.md)
- [架构说明](docs/architecture.md)
- [面试展示版收敛方案](docs/interview-edition-simplification-plan.md)

旧 Agent 试验材料仅保留为历史记录，位于 `docs/archive/agent-experiment/`，不代表当前功能。
