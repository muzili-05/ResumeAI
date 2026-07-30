package com.resumeai.resume.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.dto.BrowserJobImportRequest;
import com.resumeai.resume.entity.JobImportEntity;
import com.resumeai.resume.mapper.JobImportMapper;
import com.resumeai.resume.model.ImportedJob;
import com.resumeai.resume.service.BrowserImportTokenService;
import com.resumeai.resume.service.JobImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * JobImportServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobImportServiceImpl implements JobImportService {
    private final JobImportMapper mapper;
    private final BrowserImportTokenService tokenService;

    /**
     * 保存浏览器脚本导入的岗位信息。
     *
     * @param importToken 方法调用所需的 importToken 参数
     *
     * @param request 方法调用所需的 request 参数
     * @return 方法执行结果
     */
    @Override
    @Transactional
    public ImportedJob importFromBrowser(String importToken, BrowserJobImportRequest request) {
        String username = tokenService.resolveUsername(importToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "浏览器导入令牌无效或已过期"));
        LocalDateTime now = LocalDateTime.now();
        JobImportEntity entity = new JobImportEntity();
        entity.setOwnerUsername(username);
        entity.setJobTitle(request.jobTitle().trim());
        entity.setCompanyName(trimToNull(request.companyName()));
        entity.setJobDescription(request.jobDescription().trim());
        entity.setSourceUrl(trimToNull(request.sourceUrl()));
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        mapper.insert(entity);
        log.info(
                "event=job_imported jobImportId={} username={} hasCompany={} hasSourceUrl={}",
                entity.getId(),
                username,
                entity.getCompanyName() != null,
                entity.getSourceUrl() != null
        );
        return detail(entity);
    }

    /**
     * 查询当前用户的资源列表。
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public List<ImportedJob> list(String username) {
        return mapper.selectList(new LambdaQueryWrapper<JobImportEntity>()
                        .eq(JobImportEntity::getOwnerUsername, username)
                        .orderByDesc(JobImportEntity::getCreateTime)
                        .orderByDesc(JobImportEntity::getId)
                        .last("LIMIT 50"))
                .stream()
                .map(this::detail)
                .toList();
    }

    /**
     * 查询符合条件的数据。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    public Optional<ImportedJob> findById(Long id, String username) {
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<JobImportEntity>()
                .eq(JobImportEntity::getId, id)
                .eq(JobImportEntity::getOwnerUsername, username)
                .last("LIMIT 1"))).map(this::detail);
    }

    private ImportedJob detail(JobImportEntity entity) {
        return new ImportedJob(
                entity.getId(),
                entity.getJobTitle(),
                entity.getCompanyName(),
                entity.getJobDescription(),
                entity.getSourceUrl(),
                entity.getCreateTime()
        );
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
