package com.resumeai.knowledge.dto;

/** 校验通过的上传内容。 */
public record KnowledgeUpload(String filename, long fileSize, String text) {
}
