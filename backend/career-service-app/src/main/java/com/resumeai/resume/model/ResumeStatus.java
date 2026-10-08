package com.resumeai.resume.model;

/**
 * ResumeStatus 定义对应领域对象允许的状态。
 */
public enum ResumeStatus {
    /** PDF 已上传，正在异步提取和分析。 */
    PROCESSING,
    /** 文本和结构化资料已经生成。 */
    PARSED,
    /** 文件提取或后续分析失败。 */
    FAILED
}
