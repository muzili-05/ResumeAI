# ResumeAI

面向求职场景的 AI 简历分析平台：上传 PDF 简历，系统自动解析成结构化资料；粘贴岗位 JD，结合岗位知识库给出简历优化建议；再按 JD 进行模拟面试，逐题打分点评。

项目按企业后端的要求实现：异步任务不丢、重复消息不重复处理、外部 AI 不可用时可降级、跨服务请求可追踪，并已部署到云服务器长期运行。

## 功能

| 模块 | 用户能做什么 |
|---|---|
| 账号 | 注册、登录、退出；登录密码 RSA 加密传输，登录态可续期；个人主页查看账号资料、使用概览和最近记录，修改昵称 |
| 简历 | 上传 PDF，后台异步解析，详情页自动刷新解析进度 |
| 岗位分析 | 粘贴 JD，得到匹配分析和简历优化建议，可查看历史分析记录 |
| 模拟面试 | 按 JD 出题（基础题从题库抽取），回答后逐题评分，流式返回结果 |
| 知识检索 | 检索内置岗位知识库（Java、Redis、MQ、Vue、Docker 等 16 份文档） |

## 架构

```text
浏览器（Vue 3）
   │  HTTPS
Nginx
   │
career-service  :8080  业务服务：认证、简历、面试、AI 任务、Outbox、缓存
   │   ├─ MySQL     业务数据，Flyway 管理表结构
   │   ├─ Redis     登录态、详情缓存、接口限流
   │   └─ RabbitMQ  简历解析队列 + 死信队列
   │
   │  内部 HTTP /internal/v1（共享令牌鉴权）
   ▼
career-ai-service  :8081  AI 服务：模型网关、RAG、分析规则，不连业务数据库
   ├─ DeepSeek            文本生成
   ├─ Ollama bge-m3       文本向量化（1024 维）
   └─ Qdrant              向量检索

resume-worker  复用业务服务制品，关闭对外接口，只消费简历解析队列
```

生产环境用 Docker Compose 编排，网络分为 `app`、`data`、`ai` 三层，数据库和中间件不暴露到公网。

## 技术亮点

### 1. 简历异步解析：任务不丢、消息不重复处理

```text
上传接口 ──同一事务──▶ 简历表(PROCESSING) + Outbox 表(PENDING) ──▶ 立即返回
定时任务（每秒）──▶ 抢占事件 ──▶ 发 RabbitMQ ──▶ 收到确认后标记 SENT
消费者 ──▶ PDFBox 抽取文本 ──▶ AI 结构化解析 ──▶ 条件更新为 PARSED / FAILED
前端详情页 ──▶ 轮询状态，进入终态后停止
```

- **Transactional Outbox**：业务数据和待投递事件在同一事务提交，不会出现“简历存了、任务丢了”。
- **可靠投递**：消息持久化，publisher confirm 加不可路由退回检查；失败后指数退避重试（1 秒起，最长 60 秒，共 8 次），全部失败时把简历标成解析失败。
- **多实例安全**：用 `UPDATE … SET claim_token … LIMIT n` 抢占事件，多个实例不会重复发送；进程中途宕机时，超过 60 秒的事件会被回收重发。
- **幂等消费**：先检查状态，写回时再用 `WHERE status = 'PROCESSING'` 条件更新，重复消息不会覆盖已有结果；超过重试次数的消息进入死信队列。
- **事务外的副作用**：PDF 文件不受数据库事务管理，事务回滚时另外删除已落盘的文件。

### 2. AI 调用：可降级、可限流、可观测

- DeepSeek 调用由 Resilience4j 提供重试、熔断和舱壁隔离。模型不可用或返回的 JSON 无法解析时，退回本地规则结果，并标记结果来源、记录降级日志。
- 业务服务调用 AI 服务时，并发上限 16，超出直接返回 503 `AI_SERVICE_BUSY`，不排长队；检索超时 5 秒，生成超时 55 秒；SSE 使用独立线程池。
- 发往外部模型前，脱敏手机号、邮箱、证件号和银行卡号；用户输入用标签和系统指令隔开，降低提示词注入风险。
- 生成结果经过规则化忠实度检查（数字、技术词是否在原文中出现），结果计入监控指标。

### 3. RAG 岗位知识检索

- Markdown 知识库按标题层级切块（每块 1200 字、重叠 150 字），经 `bge-m3` 向量化后写入 Qdrant；导入有预览模式，重复导入时自动清理同一来源的旧版本。
- 线上实际用整段 JD 检索，因此先把 JD 按句拆段，再批量向量化、批量检索，每段各自去重后轮流合并，避免一个热门主题占满结果。
- 有离线评测集和质量门禁：章节 Hit@3 92.9%、JD 要求覆盖率 72.4%，并统计无关查询的误召回。混合检索（BM25 + RRF）做过对比实验，收益不抵复杂度，暂不采用。

### 4. 登录与接口安全

- JWT 配合 Redis 登录态，支持刷新令牌和服务端主动失效；登录密码先用 RSA 公钥加密再传输。
- 基于 Redis 的接口限流；服务之间用至少 32 位的共享令牌鉴权，令牌缺失时服务直接拒绝启动。

### 5. 全链路追踪与监控

- `X-Request-ID` 贯穿 API → Outbox → MQ → Worker → AI 服务，一次请求的日志能按同一个 ID 串起来。
- Micrometer + Prometheus 采集接口、AI 调用、降级、忠实度等指标。

### 6. Python 版 AI 服务（`ai-service-py/`）

用 FastAPI 按同一份内部接口约定，重写了知识检索接口。请求头校验、错误码、拆段合并规则都与 Java 版保持一致；用 167 条评测查询同时请求两个服务，返回的片段、分数和顺序全部相同，可以直接替换 Java 版作为检索后端。

## 技术栈

| 层 | 技术 |
|---|---|
| 后端 | Java 17、Spring Boot 3、Spring Security、MyBatis-Plus、Flyway、JWT |
| 中间件 | MySQL 8、Redis、RabbitMQ |
| AI | DeepSeek、LangChain4j、Resilience4j、Ollama `bge-m3`、Qdrant；Python 3.12、FastAPI、httpx |
| 前端 | Vue 3、TypeScript、Vite、Element Plus、Axios、SSE |
| 运维 | Docker Compose、Nginx、HTTPS、Prometheus |

## 目录结构

```text
backend/
  ai-contract/            服务间接口约定：路径、请求头、请求与响应模型
  platform-common/        公共组件：统一响应、错误码、请求 ID
  ai-core/                AI 能力：模型网关、RAG、提示词、输入输出防护
  career-ai-service-app/  AI 服务启动模块
  career-service-app/     业务服务启动模块，同时用作 resume-worker
ai-service-py/            Python 版 AI 服务（FastAPI）
frontend/                 Vue 3 前端
deploy/                   Nginx 配置、Prometheus 配置、线上启停脚本
scripts/                  本地启动、冒烟测试、评测与质量门禁脚本
tools/resumeai-dev-mcp/   本地开发用的只读 MCP
```

## 本地启动

后端由业务服务 `career-service`（8080）和 AI 服务 `career-ai-service`（8081）组成，两者都必须配置同一个至少 32 位的 `AI_INTERNAL_TOKEN`，缺少时启动即失败。环境变量模板见 `.env.example` 和 `.env.prod.example`，首次启动由 Flyway 自动建表。

推荐用脚本一起启动、检查和停止：

```powershell
docker compose up -d
.\scripts\run-two-service-local.ps1 -Action Start -InternalToken "请替换为至少32位随机值"
.\scripts\run-two-service-local.ps1 -Action Status
Set-Location frontend; npm install; npm run dev
# 结束时：
.\scripts\run-two-service-local.ps1 -Action Stop
```

- 加 `-WithWorker`，会额外在 8082 启动简历解析 Worker（和生产环境的 `resume-worker` 一样，不提供 `/api`，只消费解析队列），业务服务不再消费；`Status`、`Stop` 会一并处理。
- 脚本默认让 AI 服务使用 `local-demo` 模型并关闭 RAG。需要真实 DeepSeek 或 RAG 时，手动启动两个制品（在 `backend` 目录执行，以便读取项目根目录的 `.env`）：

```powershell
Set-Location backend
mvn -DskipTests package
$env:AI_INTERNAL_TOKEN = "请替换为至少32位随机值"
java -jar career-ai-service-app/target/career-ai-service-app-0.0.1-SNAPSHOT.jar
# 另开终端，用相同的令牌：
$env:AI_SERVICE_BASE_URL = "http://localhost:8081"
java -jar career-service-app/target/career-service-app-0.0.1-SNAPSHOT.jar
```

- 需要真实 RAG 时，用 `docker compose --profile rag up -d` 额外启动 Qdrant 和 Ollama（Ollama 镜像约 4.9 GB，`bge-m3` 模型约 1.2 GB）。
- Python 版检索服务的启动方式见 [ai-service-py/README.md](ai-service-py/README.md)。

## 测试与验证

| 脚本 | 验证什么 |
|---|---|
| `scripts/e2e-resume-smoke.ps1` | 注册 → 上传 → 异步解析 → 异步 AI 分析 → 请求 ID 跨服务追踪，结束后自动删除测试数据 |
| `scripts/outbox-recovery-smoke.ps1` | Outbox 投递中断后能否恢复 |
| `scripts/jwt-stability-smoke.ps1` | 登录态与令牌刷新 |
| `scripts/verify-rag-semantic.ps1` | RAG 检索评测（章节命中率、JD 覆盖率、误召回） |
| `scripts/quality-gate.ps1` | 质量门禁：构建与测试、RAG 评测、端到端回归一次跑完；默认不压测生产 |

## 部署

- 生产编排文件为 `compose.prod.yml`，包括业务服务、AI 服务、简历解析 Worker、MySQL、Redis、RabbitMQ、Qdrant、Ollama、Prometheus 等容器。
- 每个版本发布到独立目录，`current` 软链接指向当前版本，回滚时把软链接指回上一版即可。
- 线上启停脚本：`deploy/app.sh {start|stop|restart|status|logs} [服务名]`。

## 本地开发 MCP

项目内置只读开发 MCP，配置文件为 `.mcp.json`，供 Claude Code 读取项目代码、查看 Docker 状态和检索本地日志。首次使用前先构建：

```powershell
Set-Location tools\resumeai-dev-mcp
.\build.ps1
```

重新打开 Claude Code 后即可加载 `resumeai-dev`。`.mcp.json` 使用相对路径，需要在仓库根目录启动 Claude Code，换机器不用改。MCP 默认只访问当前项目目录，不执行任意 Shell 或任意 SQL；数据库工具需要另外通过环境变量提供测试库的连接信息。
