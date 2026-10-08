package com.resumeai.resume.dto;

import com.resumeai.resume.model.ResumeStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * ResumeQuery 封装对应模块的数据或业务职责。
 */
@Getter
@Setter
public class ResumeQuery {

    @Min(value = 1, message = "页码必须从 1 开始")
    private int page = 1;

    @Min(value = 1, message = "每页数量至少为 1")
    @Max(value = 50, message = "每页数量不能超过 50")
    private int size = 10;

    private ResumeStatus status;

    @Size(max = 255, message = "文件名关键词不能超过 255 个字符")
    private String keyword;
}
