# Java 与 Spring Boot

Java 后端服务通常以 Controller、Service、Repository 分层组织业务。Controller 负责参数校验和 HTTP 适配，Service 负责事务边界与业务规则，Repository 负责持久化。Spring Boot 通过自动配置、依赖注入和配置文件降低基础设施代码量。

在高并发接口中，应限制请求体大小和外部调用超时；对第三方 AI 调用使用重试、熔断和并发隔离，并提供确定性的降级结果。数据库更新要使用条件状态迁移，防止异步重复消息覆盖已经完成的业务状态。
