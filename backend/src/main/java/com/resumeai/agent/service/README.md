# Agent service 包说明

这里是历史包名的占位目录，目前不放 Java 类。

Agent 代码已经按职责拆分到以下包：

- `service.run`：Agent 运行入口和运行状态
- `service.planning`：计划生成与持久化
- `service.workflow`：步骤编排和执行
- `service.runtime.*`：checkpoint、lease、故障恢复
- `service.messaging`：RabbitMQ 任务派发服务
- `service.confirmation`：人工确认服务
- `service.evidence`：简历证据业务服务
- `service.trace`：执行链路追踪服务

工具和领域支持类不属于 service：它们分别位于 `agent.tool`、`agent.artifact`、`agent.workflow`、`agent.messaging` 等包。

保留这个说明文件是为了让 IDE 中能看到目录，同时防止新代码再次全部堆回旧的 `agent.service` 包。
