package com.resumeai.interview.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.resumeai.interview.dto.CreateInterviewRecordRequest;
import com.resumeai.interview.dto.InterviewRecordResponse;
import com.resumeai.interview.entity.InterviewRecordEntity;
import com.resumeai.interview.mapper.InterviewRecordMapper;
import com.resumeai.interview.service.InterviewRecordService;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * InterviewRecordServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class InterviewRecordServiceImpl
        extends ServiceImpl<InterviewRecordMapper, InterviewRecordEntity>
        implements InterviewRecordService {
    private static final int MAX_HISTORY_SIZE = 100;

    private final ResumeService resumeService;

    /**
     * 创建业务记录。
     *
     * @param request 方法调用所需的 request 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public InterviewRecordResponse create(CreateInterviewRecordRequest request, String username) {
        if (request.resumeId() != null && resumeService.findById(request.resumeId(), username).isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在");
        }
        InterviewRecordEntity entity = new InterviewRecordEntity();
        entity.setOwnerUsername(username);
        entity.setResumeId(request.resumeId());
        entity.setQuestion(request.question());
        entity.setAnswer(request.answer());
        entity.setScore(request.score());
        entity.setFeedback(request.feedback());
        entity.setCreateTime(LocalDateTime.now());
        save(entity);
        log.info(
                "event=interview_record_created recordId={} resumeId={} username={} score={}",
                entity.getId(), entity.getResumeId(), username, entity.getScore()
        );
        return toResponse(entity);
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public List<InterviewRecordResponse> list(String username) {
        return list(new LambdaQueryWrapper<InterviewRecordEntity>()
                        .eq(InterviewRecordEntity::getOwnerUsername, username)
                        .orderByDesc(InterviewRecordEntity::getCreateTime)
                        .orderByDesc(InterviewRecordEntity::getId)
                        .last("LIMIT " + MAX_HISTORY_SIZE))
                .stream()
                .map(this::toResponse)
                .toList();
    }

    private InterviewRecordResponse toResponse(InterviewRecordEntity entity) {
        return new InterviewRecordResponse(
                entity.getId(),
                entity.getResumeId(),
                entity.getQuestion(),
                entity.getAnswer(),
                entity.getScore(),
                entity.getFeedback(),
                entity.getCreateTime()
        );
    }
}
