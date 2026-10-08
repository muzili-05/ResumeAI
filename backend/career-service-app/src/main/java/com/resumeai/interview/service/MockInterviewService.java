package com.resumeai.interview.service;

import com.resumeai.interview.dto.InterviewSessionResponse;
import com.resumeai.interview.dto.StartInterviewRequest;

import java.util.List;

/**
 * Defines the mock interview session workflow.
 */
public interface MockInterviewService {
    /**
     * 创建模拟面试会话并生成第一道问题。
     *
     * @param request 简历编号和目标 JD
     * @param username 当前用户名
     * @return 新建的面试会话
     */
    InterviewSessionResponse start(StartInterviewRequest request, String username);

    /**
     * 提交当前回答、完成评分并生成下一题。
     *
     * @param sessionId 面试会话编号
     * @param answer 当前回答
     * @param username 当前用户名
     * @return 更新后的面试会话
     */
    InterviewSessionResponse answer(Long sessionId, String answer, String username);

    /**
     * 提前结束面试并计算总分。
     *
     * @param sessionId 面试会话编号
     * @param username 当前用户名
     * @return 已完成的面试会话
     */
    InterviewSessionResponse finish(Long sessionId, String username);

    /**
     * 查询当前用户的面试会话列表。
     *
     * @param username 当前用户名
     * @return 面试会话列表
     */
    List<InterviewSessionResponse> list(String username);

    /**
     * 查询指定面试会话和全部问答轮次。
     *
     * @param id 面试会话编号
     * @param username 当前用户名
     * @return 面试会话详情
     */
    InterviewSessionResponse detail(Long id, String username);
}
