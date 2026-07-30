package com.resumeai.interview.service;

import com.resumeai.interview.dto.CreateInterviewRecordRequest;
import com.resumeai.interview.dto.InterviewRecordResponse;

import java.util.List;

/**
 * Manages the current user's interview records.
 */
public interface InterviewRecordService {
    /**
     * 创建一条当前用户的面试记录。
     *
     * @param request 面试记录内容
     * @param username 当前用户名
     * @return 创建后的面试记录
     */
    InterviewRecordResponse create(CreateInterviewRecordRequest request, String username);

    /**
     * 查询当前用户的历史面试记录。
     *
     * @param username 当前用户名
     * @return 面试记录列表
     */
    List<InterviewRecordResponse> list(String username);
}
