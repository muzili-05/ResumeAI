-- 用户上传的知识库文档：只存提取出的文字，向量在 Qdrant；id 自增，按 id 倒序就是按上传时间倒序。
CREATE TABLE IF NOT EXISTS knowledge_documents (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 filename VARCHAR(255) NOT NULL,
 file_size BIGINT NOT NULL,
 content MEDIUMTEXT NOT NULL,
 status VARCHAR(16) NOT NULL,
 chunk_count INT NOT NULL DEFAULT 0,
 error_message VARCHAR(255),
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_knowledge_documents_owner (owner_username, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
