package com.resumeai.jobapplication.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;

/** 投递记录分页参数。 */
@Getter
@Setter
public class JobApplicationQuery {
    @Min(value = 1, message = "页码必须从 1 开始")
    private int page = 1;

    @Min(value = 1, message = "每页数量至少为 1")
    @Max(value = 50, message = "每页数量不能超过 50")
    private int size = 10;
}
