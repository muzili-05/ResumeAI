package com.resumeai.resume.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * BrowserJobImportRequest 封装接口请求参数并声明输入校验规则。
 */
public record BrowserJobImportRequest(
        @NotBlank(message = "岗位名称不能为空")
        @Size(max = 255, message = "岗位名称不能超过 255 个字符") String jobTitle,
        @Size(max = 255, message = "公司名称不能超过 255 个字符") String companyName,
        @NotBlank(message = "岗位 JD 不能为空")
        @Size(max = 20000, message = "岗位 JD 不能超过 20000 个字符") String jobDescription,
        @Size(max = 1000, message = "来源地址不能超过 1000 个字符") String sourceUrl
) {
}
