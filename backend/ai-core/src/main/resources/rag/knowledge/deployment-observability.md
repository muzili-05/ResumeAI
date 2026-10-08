# Java 服务发布、性能指标与可观测性证据

## Flyway 版本迁移与恢复边界

Flyway 版本化迁移按版本顺序执行，并在 schema history 中保存执行信息与校验和。已经应用到持久环境的版本脚本应保持不变，后续修正使用新迁移。应用包回滚不等于数据库结构回滚；删除列、修改类型等变化需要提前检查旧版兼容性及数据恢复方法。简历声称“实现数据库迁移”时，应能说明版本管理、失败处理和验证方式，不能仅用引入 Flyway 依赖作为证明。

## Spring Boot Actuator 与 Prometheus 指标

Spring Boot Actuator 可通过 prometheus 端点提供抓取格式，需具备相应依赖和端点暴露配置。端点可访问不等于业务健康：接口错误率、延迟、AI 调用失败与降级、队列积压重试、RAG 空召回和 SSE 超时都需要结合业务解释。监控标签避免放入简历正文、密钥或大量不同用户标识；异常日志保留关联标识和错误类别以支持定位。

### 性能优化的 P95、吞吐量与比较条件

P95 延迟表示指定样本或统计窗口中约 95% 的请求耗时不超过该值，不是平均耗时。Prometheus Histogram 可聚合桶后计算分位数，不能把多个实例各自的 P95 简单平均作为整体 P95。简历若写“接口提升 50%”，应说明优化对象、前后数值、单位、负载、数据量和时间窗口；没有测试报告时只能建议补证，不能替候选人生成数字。

## CI/CD 发布验证与回滚证据

交付应按项目约定完成后端测试、前端测试和构建，发布前确认目标环境、备份和可恢复版本。版本目录与 current 符号链接可辅助切换应用版本，但文件存在不证明回滚可用，仍需校验依赖、配置及数据库兼容性。面试中的有效证据包括一次真实发布的变更范围、健康读回、失败后的恢复步骤；本知识段是核对方法，不代表候选人已经做过生产发布。

## 参考来源

- [Flyway 版本化迁移与校验和](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/versioned-migrations)
- [Spring Boot Actuator 指标与 Prometheus](https://docs.spring.io/spring-boot/reference/actuator/metrics.html)
- [Prometheus Histogram、Summary 与分位数](https://prometheus.io/docs/practices/histograms/)
