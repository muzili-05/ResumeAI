"""服务配置，环境变量名沿用 Java 版。"""

import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    """启动时从环境变量读取一次的配置。"""

    internal_token: str
    rag_enabled: bool
    qdrant_url: str
    collection: str
    embedding_base_url: str
    embedding_model: str
    embedding_dimension: int
    top_k: int
    max_search_k: int
    min_score: float
    # 以下几项 Java 版写死在配置文件里，没有对应的环境变量。
    query_max_length: int = 2000
    max_result_content_chars: int = 700
    qdrant_connect_timeout_s: float = 1.0
    qdrant_read_timeout_s: float = 5.0
    embedding_timeout_s: float = 30.0

    @classmethod
    def from_env(cls) -> "Settings":
        """读取环境变量，缺省值与 Java 版一致。"""
        env = os.environ.get
        if len(env("AI_INTERNAL_TOKEN", "")) < 32:
            # 与 Java 版一致：token 太短容易被猜中，启动时直接失败，不带着弱口令运行。
            raise ValueError("AI_INTERNAL_TOKEN 至少需要 32 个字符")
        return cls(
            internal_token=env("AI_INTERNAL_TOKEN", ""),
            rag_enabled=env("RAG_ENABLED", "false").lower() == "true",
            qdrant_url=env("RAG_QDRANT_URL", "http://localhost:6333").rstrip("/"),
            collection=env("RAG_QDRANT_COLLECTION", "resumeai_knowledge"),
            embedding_base_url=env("RAG_EMBEDDING_BASE_URL", "http://localhost:11434").rstrip("/"),
            embedding_model=env("RAG_EMBEDDING_MODEL", "bge-m3"),
            embedding_dimension=int(env("RAG_EMBEDDING_DIMENSION", "1024")),
            top_k=int(env("RAG_TOP_K", "5")),
            max_search_k=int(env("RAG_MAX_SEARCH_K", "20")),
            min_score=float(env("RAG_MIN_SCORE", "0.52")),
        )
