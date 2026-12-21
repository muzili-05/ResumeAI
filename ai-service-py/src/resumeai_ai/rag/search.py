"""知识库检索：查询向量化后到 Qdrant 批量检索，失败时降级为空结果。"""

import logging
import math

import httpx

from resumeai_ai.config import Settings
from resumeai_ai.rag import segments

log = logging.getLogger(__name__)


class RagSearchService:
    """只读检索 Java 导入器写入的知识库集合。"""

    def __init__(self, settings: Settings, http: httpx.Client):
        """保存配置和共享的 HTTP 客户端。"""
        self.settings = settings
        self.http = http

    def search(self, query: str, top_k: int | None) -> list[dict]:
        """按接口文档 5.2 的步骤检索；依赖失败或超时返回空列表，不抛给调用方。"""
        s = self.settings
        if not s.rag_enabled or not query.strip():
            return []
        query = query.strip()[: s.query_max_length]
        requested = max(1, min(top_k or s.top_k, s.max_search_k))
        candidate = min(s.max_search_k, requested * 2)
        try:
            parts = segments.split(query)
            vectors = self._embed(parts)
            batches = self._search_batch(vectors, candidate)
            per_segment = [self._accepted(batch, requested) for batch in batches]
            results = segments.merge(per_segment, requested)
        except Exception as exc:  # 检索只是辅助资料，任何失败都降级，不影响简历优化和出题
            log.warning("RAG 检索不可用：event=rag_search_unavailable reason=%s", type(exc).__name__)
            return []
        return [self._limit_content(r) for r in results]

    def _embed(self, texts: list[str]) -> list[list[float]]:
        """调用 Ollama 一次向量化全部段，并检查条数和维度。"""
        response = self.http.post(
            f"{self.settings.embedding_base_url}/api/embed",
            json={"model": self.settings.embedding_model, "input": texts},
            timeout=httpx.Timeout(self.settings.embedding_timeout_s, connect=self.settings.qdrant_connect_timeout_s),
        )
        response.raise_for_status()
        vectors = response.json()["embeddings"]
        if len(vectors) != len(texts) or any(len(v) != self.settings.embedding_dimension for v in vectors):
            raise ValueError("向量条数或维度与预期不符")
        return vectors

    def _search_batch(self, vectors: list[list[float]], limit: int) -> list[list[dict]]:
        """每段一个 search，一次请求发给 Qdrant；返回组数必须和段数一致。"""
        searches = [
            {"vector": v, "limit": limit, "with_payload": True, "score_threshold": self.settings.min_score}
            for v in vectors
        ]
        response = self.http.post(
            f"{self.settings.qdrant_url}/collections/{self.settings.collection}/points/search/batch",
            json={"searches": searches},
            timeout=httpx.Timeout(self.settings.qdrant_read_timeout_s, connect=self.settings.qdrant_connect_timeout_s),
        )
        response.raise_for_status()
        body = response.json()
        if body.get("status") != "ok" or len(body["result"]) != len(vectors):
            raise ValueError("Qdrant 检索响应不完整")
        return body["result"]

    def _accepted(self, hits: list[dict], limit: int) -> list[dict]:
        """跳过分数异常、低于阈值或正文为空的点，按来源加正文去重，最多保留 limit 条。"""
        unique: dict[str, dict] = {}
        for hit in hits:
            score = hit.get("score")
            payload = hit.get("payload") or {}
            content = payload.get("content") or ""
            if not isinstance(score, (int, float)) or not math.isfinite(score):
                continue
            if score < self.settings.min_score or not content.strip():
                continue
            source = payload.get("source") or ""
            unique.setdefault(source + "\n" + content, {
                "id": str(hit["id"]),
                "score": score,
                "content": content,
                "source": source,
                "section": payload.get("section") or "",
            })
            if len(unique) >= limit:
                break
        return list(unique.values())

    def _limit_content(self, result: dict) -> dict:
        """正文超过上限时截断。"""
        limit = self.settings.max_result_content_chars
        if len(result["content"]) <= limit:
            return result
        return {**result, "content": result["content"][:limit]}
