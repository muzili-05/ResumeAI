# RAG 与 Qdrant

RAG 先将知识文档切片，再用同一个 Embedding 模型把文档和查询转换为向量，写入 Qdrant Collection。查询时取相似度最高的片段拼入模型上下文，并要求模型只用片段校验技术事实，不把知识片段伪装成用户经历。

同一个 Collection 内所有向量必须使用一致的维度和距离度量。ResumeAI 默认使用 Ollama bge-m3，向量维度 1024、Cosine 相似度；模型变更时必须重新建集合或执行受控迁移。
