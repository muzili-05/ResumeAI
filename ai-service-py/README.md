# ai-service-py

ResumeAI 的 Python 版 AI 服务。按 `docs/contracts/` 下的接口文档实现，用来逐个替换 Java 的 `career-ai-service-app`。目前只实现了 `POST /internal/v1/rag/search`。

## 本地运行

需要先装 [uv](https://docs.astral.sh/uv/)。Python 3.12 由 uv 自动安装。

```powershell
cd ai-service-py
uv sync
$env:AI_INTERNAL_TOKEN = "<与 career-service 相同的值>"
$env:RAG_ENABLED = "true"
uv run uvicorn resumeai_ai.app:create_app --factory --port 8091
```

环境变量名、默认值都和 Java 版一样，见接口文档 5.4 节。Qdrant 和 Ollama 用仓库根目录 `docker-compose.yml` 里的那两个容器。
