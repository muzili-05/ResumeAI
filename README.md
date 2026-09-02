# CareerPilot / ResumeAI Agent

CareerPilot 是 AI 求职 Agent 项目，解决简历解析、JD 分析、证据链、事实校验、人工确认和
可靠异步执行问题。它与 FlashSale 秒杀系统完全独立。

## 当前状态

| 阶段 | 状态 | 说明 |
|---|---|---|
| A0 | 功能验收通过 | AI Job、幂等、状态查询、基础前后端 |
| A1 | 完整验收通过 | Agent Run/Step/Artifact/Checkpoint、恢复和时间线 |
| A2 | 完整验收通过 | 结构化工具、证据锚点、前端证据追溯 |
| A3 | 完整验收通过 | 受控 Planner、白名单工具、预算/截止时间、ToolCall 审计 |
| A4 | 完整验收通过 | Claim 事实门禁、人工确认、`WAITING_HUMAN` 与刷新恢复 |
| A5 | 完整验收通过 | Transactional Outbox、独立 Runtime、ACK、幂等、DLQ、双实例恢复 |
| A6.1 | 阶段验收通过 | `ModelGateway` 抽象、Provider 配置、无密钥降级门禁 |
| A6.2 | 阶段验收通过 | 固定评测集、可重复评测执行器、一条命令验收 |
| A6.3 | 阶段验收通过 | 模型调用字符级计量快照，尚非真实 Token/成本 |
| A6.4 | 阶段验收通过 | Provider usage 字段、成本配置口径、DeepSeek HTTP 合约测试；无 usage 时显式标记字符估算 |

A5 的准确边界：Runtime 是同一个后端 JAR 以无 Web 模式启动的独立进程，不是第二个 Maven
服务；A5 验收是可靠性和故障正确性，不是生产容量或模型质量评测。A6.1 已把业务模型
调用统一收口到 `ModelGateway`，A6.2 已新增固定评测集，A6.3 已新增字符级计量快照，
A6.4 已补齐 Provider usage 和成本配置口径；DeepSeek 真实 Provider smoke 和 A6 固定小样本
结构评测已通过，但不能写成生产大样本质量对比或模型优劣结论。

## 目录

```text
careerpilot-agent/
├─ backend/                 Java 17 + Spring Boot 后端
├─ frontend/                Vue 3 前端
├─ scripts/                 自动验收与故障演练脚本
├─ docs/                    设计文档和验收报告
├─ tools/                   JD 导入等辅助工具
├─ docker-compose.yml       本地 MySQL/Redis/RabbitMQ
├─ .env.example             本地配置示例
└─ pom.xml                  后端 Maven 聚合入口
```

## 常用命令

后端测试：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent\backend
mvn.cmd test
```

前端测试：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent\frontend
npm run test
npm run lint
npm run build
```

项目级验收：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent
pwsh -NoProfile -File .\scripts\verify-project.ps1
```

生产服务器部署（Docker Compose）：

- [部署结构、环境变量、HTTPS、更新与备份指南](docs/production-deployment.md)
- 生产编排文件：`compose.prod.yml`
- 生产配置模板：`.env.prod.example`

A6 固定评测与 Provider usage 合约验收：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent
pwsh -NoProfile -File .\scripts\verify-a6-model-evaluation.ps1
```

真实 DeepSeek Provider smoke 需要非空 `DEEPSEEK_API_KEY`；没有 Key 时不要把结果写成通过：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent
pwsh -NoProfile -File .\scripts\verify-a6-real-provider-smoke.ps1
```

A6 评测报告生成：

```powershell
Set-Location D:\MyJobSpark\careerpilot-agent
pwsh -NoProfile -File .\scripts\run-a6-model-evaluation-report.ps1 -Provider local-demo
pwsh -NoProfile -File .\scripts\run-a6-model-evaluation-report.ps1 -Provider deepseek
```

第二条需要非空 `DEEPSEEK_API_KEY`；无 Key 时会失败或在显式传入 `-AllowMissingKey` 后生成
`blocked=true` 报告；有 Key 且传入 `-AllowFailedEvaluation` 时会保留真实 Provider 的失败报告。
该参数不是“放水通过”，只用于审计失败原因。默认不传该参数时，质量门禁失败会让脚本失败退出；
当前本地 DeepSeek 严格模式报告为 4/4 通过。

## 验收报告

- [A1 验收报告](docs/verification/phase-4-career-agent-a1-report.md)
- [A2 验收报告](docs/verification/phase-5-career-agent-a2-report.md)
- [A3 验收报告](docs/verification/phase-6-career-agent-a3-report.md)
- [A4 验收报告](docs/verification/phase-7-career-agent-a4-report.md)
- [A5.1 验收报告](docs/verification/phase-8-career-agent-a51-report.md)
- [A5.2 验收报告](docs/verification/phase-9-career-agent-a52-report.md)
- [A6.1 验收报告](docs/verification/phase-10-career-agent-a61-report.md)
- [A6.2 验收报告](docs/verification/phase-11-career-agent-a62-report.md)
- [A6.3 验收报告](docs/verification/phase-12-career-agent-a63-report.md)
- [A6.4 验收报告](docs/verification/phase-13-career-agent-a64-report.md)
