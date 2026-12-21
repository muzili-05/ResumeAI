"""把多主题查询拆段检索，再把各段结果轮流合并。"""

import re

MAX_SEGMENTS = 20
MIN_SEGMENT_CHARS = 6
SEPARATOR = re.compile(r"[\n；;。]")


def split(query: str) -> list[str]:
    """按换行和句末标点拆段，去掉过短的段和以冒号结尾的标题行；一段都不剩时整个查询作为一段。"""
    segments: dict[str, None] = {}  # dict 去重且保持插入顺序
    for part in SEPARATOR.split(query):
        segment = part.strip()
        heading = segment.endswith(("：", ":"))
        if not heading and len(segment) >= MIN_SEGMENT_CHARS:
            segments[segment] = None
        if len(segments) == MAX_SEGMENTS:
            break
    return list(segments) or [query.strip()]


def merge(per_segment: list[list[dict]], limit: int) -> list[dict]:
    """第 1 段固定排最前，其余非空段按各自最高分降序，然后每轮从每段取一条，去重取满 limit 条。"""
    rest = sorted((r for r in per_segment[1:] if r), key=lambda r: r[0]["score"], reverse=True)
    ordered = [per_segment[0], *rest]
    merged: dict[str, dict] = {}
    rounds = max(len(r) for r in ordered)
    for round_index in range(rounds):
        for results in ordered:
            if round_index < len(results):
                item = results[round_index]
                merged.setdefault(item["source"] + "\n" + item["content"], item)
                if len(merged) == limit:
                    return list(merged.values())
    return list(merged.values())
