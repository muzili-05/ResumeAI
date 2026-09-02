# 发布与可观测性

Flyway 按版本执行数据库迁移，已经执行的脚本不可修改。Prometheus 从 Spring Boot Actuator 的 prometheus 端点抓取指标，重点关注接口延迟、AI 成功与降级、队列重试、RAG 命中和 SSE 超时。

CI/CD 必须先通过后端测试、前端测试和镜像构建，再发布到生产环境。发布前备份 MySQL 与文件卷，版本目录和 current 符号链接提供可回滚能力。
