package com.resumeai.jobapplication.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.api.PageResponse;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.jobapplication.dto.CreateJobApplicationRequest;
import com.resumeai.jobapplication.dto.JobApplicationQuery;
import com.resumeai.jobapplication.dto.JobApplicationResponse;
import com.resumeai.jobapplication.entity.JobApplicationEntity;
import com.resumeai.jobapplication.entity.JobApplicationStatusHistoryEntity;
import com.resumeai.jobapplication.mapper.JobApplicationMapper;
import com.resumeai.jobapplication.mapper.JobApplicationStatusHistoryMapper;
import com.resumeai.jobapplication.model.JobApplicationStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 投递记录的新增、分页查询和状态变更。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobApplicationService {
    private final JobApplicationMapper mapper;
    private final JobApplicationStatusHistoryMapper historyMapper;

    /** 新增一条投递，初始状态为已投。 */
    public JobApplicationResponse create(CreateJobApplicationRequest request, String username) {
        LocalDateTime now = LocalDateTime.now();
        JobApplicationEntity entity = new JobApplicationEntity();
        entity.setOwnerUsername(username);
        entity.setCompany(request.company());
        entity.setJobTitle(request.jobTitle());
        entity.setAppliedTime(request.appliedTime());
        entity.setStatus(JobApplicationStatus.APPLIED);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        mapper.insert(entity);
        return JobApplicationResponse.from(entity);
    }

    /** 按投递时间从新到旧查询本人的投递，时间相同按编号倒序。 */
    public PageResponse<JobApplicationResponse> page(JobApplicationQuery query, String username) {
        Page<JobApplicationEntity> result = mapper.selectPage(
                new Page<>(query.getPage(), query.getSize()),
                new LambdaQueryWrapper<JobApplicationEntity>()
                        .eq(JobApplicationEntity::getOwnerUsername, username)
                        .orderByDesc(JobApplicationEntity::getAppliedTime)
                        .orderByDesc(JobApplicationEntity::getId));
        return new PageResponse<>(
                result.getRecords().stream().map(JobApplicationResponse::from).toList(),
                result.getTotal(),
                result.getPages(),
                Math.toIntExact(result.getCurrent()),
                Math.toIntExact(result.getSize()));
    }

    /** 把投递推进到目标状态并记录历史，两步在同一事务里同时生效或同时撤销。 */
    @Transactional
    public JobApplicationResponse changeStatus(Long id, JobApplicationStatus target, String username) {
        requireOwned(id, username);
        JobApplicationStatus from = target.getPrevious();
        LocalDateTime now = LocalDateTime.now();
        if (from == null || mapper.advanceStatus(id, from, target, now) == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "状态只能按“已投 → 面试 → 结束”逐步变更");
        }
        recordHistory(id, from, target, now);
        log.info("投递状态已变更：event=job_application_status_changed id={} from={} to={}", id, from, target);
        return JobApplicationResponse.from(mapper.selectById(id));
    }

    /** 确认投递属于当前用户；别人的和不存在的都返回 404，不暴露记录是否存在。 */
    private void requireOwned(Long id, String username) {
        boolean owned = mapper.exists(new LambdaQueryWrapper<JobApplicationEntity>()
                .eq(JobApplicationEntity::getId, id)
                .eq(JobApplicationEntity::getOwnerUsername, username));
        if (!owned) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "投递记录不存在");
        }
    }

    /** 写一条状态变更历史。 */
    private void recordHistory(Long id, JobApplicationStatus from, JobApplicationStatus to, LocalDateTime now) {
        JobApplicationStatusHistoryEntity history = new JobApplicationStatusHistoryEntity();
        history.setApplicationId(id);
        history.setFromStatus(from);
        history.setToStatus(to);
        history.setChangeTime(now);
        historyMapper.insert(history);
    }
}
