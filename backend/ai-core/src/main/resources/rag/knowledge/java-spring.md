# Java 与 Spring Boot：事务、并发和项目证据

## Spring 分层职责与依赖注入

Java 后端常由 Controller 负责参数校验和 HTTP 适配，Service 负责业务规则与事务边界，Repository 或 Mapper 负责持久化。Spring Boot 自动配置不等于自动完成权限、幂等和一致性设计。判断候选人的 Spring Boot 经验，应寻找接口入口、业务调用、数据更新和异常处理的原文描述；仅列出框架名称，不能证明其设计过事务边界。

## Spring 事务代理与自调用

Spring 默认代理模式下，事务拦截依赖调用经过代理对象。同一对象内部通过 this 调用另一个带 @Transactional 的方法，不会因此启动该方法声明的新事务边界。如果外层已经有事务，内部代码仍可能在外层事务中执行，不能概括为“自调用时所有数据库操作都无事务”。排查时确认 Bean 由 Spring 管理、调用入口、代理模式及实际使用的事务管理器。

### Spring 事务回滚与异常处理

在未定制回滚规则时，Spring 声明式事务默认因 RuntimeException 和 Error 回滚，受检异常默认不触发回滚。业务若需要受检异常回滚，应明确配置相应异常类型。捕获异常后正常返回可能使事务提交；日志记录不等于回滚。验证转账、状态更新等操作，应在第二次写入失败后读取数据库，确认第一次写入也按预期撤销。

### Spring 异步线程与外部调用边界

常规 PlatformTransactionManager 的事务绑定当前线程，不会自动传播到方法中新启动的线程。异步任务需要在自身执行入口建立适用的事务。数据库事务也不会自动回滚已发出的 HTTP 请求或 RabbitMQ 消息。调用外部 AI 服务应限制超时、并发和重试范围，避免长期占用数据库连接；跨数据库与消息发送的一致性可结合 Outbox、幂等和补偿设计。

## Java 并发：可见性不等于复合操作原子性

volatile 的写入与后续读取具有 happens-before 关系，可以解决相应的可见性和排序问题；count++ 包含读取、计算和写回，不能因字段是 volatile 就认为整体原子。根据不变量选择 synchronized、锁、原子类或数据库条件更新。一个 JVM 内的锁不直接保护多实例共享数据库中的业务状态。面试应追问共享资源、竞争时序和选择该并发控制位置的原因。

### Java 异步任务的状态竞争与幂等

重复回调和迟到结果可能同时更新同一任务。推荐按允许的前置状态执行条件更新，并检查受影响行数；条件不满足时读取当前状态，区分已完成、已取消与真正异常。不能仅凭“先查询状态再更新”保证并发安全。简历中写有“异步处理”，不能据此认定掌握幂等；需要补充重复执行测试、终态保护或唯一约束等真实证据。

## 参考来源

- [Spring 事务注解与代理模式](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/annotations.html)
- [Spring 声明式事务回滚规则](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/rolling-back.html)
- [Spring Transactional API 的线程边界](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/transaction/annotation/Transactional.html)
- [Java 并发包的内存一致性约定](https://docs.oracle.com/javase/8/docs/api/java/util/concurrent/package-summary.html)
