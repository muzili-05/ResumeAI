package com.resumeai.resume.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.api.PageResponse;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.outbox.service.OutboxService;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.cache.ResumeCacheInvalidator;
import com.resumeai.resume.dto.ResumeQuery;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeDetail;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/**
 * ResumeServiceImpl 实现对应领域的核心业务流程。
 */
@Service
@Slf4j
public class ResumeServiceImpl
        extends ServiceImpl<ResumeMapper, ResumeEntity>
        implements ResumeService {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private final OutboxService outboxService;
    private final ResumeCacheService cacheService;
    private final ResumeCacheInvalidator cacheInvalidator;
    private final Path storagePath;



    /**
     * @param outboxService 可靠事件写入服务
     * @param cacheService 简历缓存服务
     * @param cacheInvalidator 事务提交后的缓存清理能力
     * @param storagePath 原始 PDF 存储目录
     */
    public ResumeServiceImpl(
            OutboxService outboxService,
            ResumeCacheService cacheService,
            ResumeCacheInvalidator cacheInvalidator,
            @Value("${resume.storage-path:./data/resumes}") String storagePath
    ) {
        this.outboxService = outboxService;
        this.cacheService = cacheService;
        this.cacheInvalidator = cacheInvalidator;
        this.storagePath = Paths.get(storagePath).toAbsolutePath().normalize();
    }

    /**
     * 上传并创建一份待解析简历。
     *
     * @param file 方法调用所需的 file 参数
     *
     * @param username 方法调用所需的 username 参数
     * @return 方法执行结果
     */
    @Override
    @Transactional
    public ResumeDetail upload(MultipartFile file, String username) {
        validate(file);//判断文件是否存在
        String original = file.getOriginalFilename() == null
                ? "resume.pdf"
                : StringUtils.cleanPath(file.getOriginalFilename());
        String stored = UUID.randomUUID() + ".pdf";
        Path target = storagePath.resolve(stored).normalize();

        if (!target.startsWith(storagePath)) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件存储路径配置不合法");
        }

        try {
            Files.createDirectories(storagePath);
            file.transferTo(target);
            registerRollbackCleanup(target);

            LocalDateTime now = LocalDateTime.now();
            ResumeEntity entity = new ResumeEntity();
            entity.setOwnerUsername(username);
            entity.setOriginalFilename(original);
            entity.setStoredFilename(stored);
            entity.setFilePath(target.toString());
            entity.setStatus(ResumeStatus.PROCESSING.name());
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            save(entity);

            outboxService.enqueueResumeParsing(entity.getId());
            log.info(
                    "简历已上传：event=resume_uploaded resumeId={} username={} fileSize={} status={}",
                    entity.getId(), username, file.getSize(), entity.getStatus()
            );
            return detail(entity);
        } catch (IOException exception) {
            delete(target);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "简历文件保存失败");
        } catch (RuntimeException exception) {
            delete(target);
            throw exception;
        }
    }

    /**
     * 删除当前用户拥有的指定资源。
     *
     * @param id 方法调用所需的 id 参数
     *
     * @param username 方法调用所需的 username 参数
     */
    @Override
    @Transactional
    public void delete(Long id, String username) {
        ResumeEntity entity = getOne(new LambdaQueryWrapper<ResumeEntity>()
                .eq(ResumeEntity::getId, id)
                .eq(ResumeEntity::getOwnerUsername, username)
                .last("LIMIT 1"), false);
        if (entity == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在");
        }

        if (!removeById(id)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在");
        }
        cacheInvalidator.evictDetailAfterCommit(username, id);
        deleteStoredFileAfterCommit(entity.getFilePath());
        log.info("简历已删除：event=resume_deleted resumeId={} username={}", id, username);
    }

    /**
     * 执行 page 对应的业务操作。
     *
     * @param username 方法调用所需的 username 参数
     *
     * @param query 方法调用所需的 query 参数
     * @return 方法执行结果
     */
    @Override
    public PageResponse<ResumeDetail> page(String username, ResumeQuery query) {
        String keyword = StringUtils.hasText(query.getKeyword())
                ? query.getKeyword().trim()
                : null;

        LambdaQueryWrapper<ResumeEntity> wrapper = new LambdaQueryWrapper<ResumeEntity>()
                // 列表轮询不读取 original_text LONGTEXT，避免反复传输整份简历正文。
                .select(
                        ResumeEntity::getId,
                        ResumeEntity::getOwnerUsername,
                        ResumeEntity::getOriginalFilename,
                        ResumeEntity::getStoredFilename,
                        ResumeEntity::getParsedProfile,
                        ResumeEntity::getStatus,
                        ResumeEntity::getErrorMessage,
                        ResumeEntity::getCreateTime,
                        ResumeEntity::getUpdateTime
                )
                .eq(ResumeEntity::getOwnerUsername, username)
                .eq(query.getStatus() != null, ResumeEntity::getStatus,
                        query.getStatus() == null ? null : query.getStatus().name())
                .like(StringUtils.hasText(keyword), ResumeEntity::getOriginalFilename, keyword)
                .orderByDesc(ResumeEntity::getCreateTime)
                .orderByDesc(ResumeEntity::getId);

        Page<ResumeEntity> entityPage = page(new Page<>(query.getPage(), query.getSize()), wrapper);
        return new PageResponse<>(
                entityPage.getRecords().stream()
                        .map(this::detail)
                        .toList(),
                entityPage.getTotal(),
                entityPage.getPages(),
                Math.toIntExact(entityPage.getCurrent()),
                Math.toIntExact(entityPage.getSize())
        );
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
    public Optional<ResumeDetail> findById(Long id, String username) {
        Optional<ResumeDetail> cached = cacheService.getDetail(username, id);
        if (cached.isPresent()) {
            return cached;
        }

        Optional<ResumeDetail> result = Optional.ofNullable(getOne(new LambdaQueryWrapper<ResumeEntity>()
                        .eq(ResumeEntity::getId, id)
                        .eq(ResumeEntity::getOwnerUsername, username)
                        .last("LIMIT 1"), false))
                .map(this::detail);
        result.filter(detail -> detail.status() != ResumeStatus.PROCESSING)
                .ifPresent(detail -> cacheService.putDetail(username, detail));
        return result;
    }

    /**
     * 把解析失败的简历重置为解析中，并在同一事务里写入解析事件。
     *
     * @param id 简历编号
     * @param username 当前用户名
     * @return 重置后的简历详情
     */
    @Override
    @Transactional
    public ResumeDetail reparse(Long id, String username) {
        LocalDateTime now = LocalDateTime.now();
        ResumeEntity entity = getOne(new LambdaQueryWrapper<ResumeEntity>()
                .eq(ResumeEntity::getId, id)
                .eq(ResumeEntity::getOwnerUsername, username));

        if (entity == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,"简历不存在");
        }

        int result = baseMapper.resetFailedToProcessing(id, now);
        if (result == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "只有解析失败的简历才能重新解析");
        }
        outboxService.enqueueResumeParsing(id);
        cacheInvalidator.evictDetailAfterCommit(username, id);

        return detail(getById(id));
    }

    /**
     * 查看简历详情
     * @param entity
     * @return
     */
    private ResumeDetail detail(ResumeEntity entity) {
        return new ResumeDetail(
                entity.getId(),
                entity.getOriginalFilename(),
                entity.getStoredFilename(),
                entity.getOriginalText(),
                entity.getParsedProfile(),
                ResumeStatus.valueOf(entity.getStatus()),
                entity.getErrorMessage(),
                entity.getCreateTime(),
                entity.getUpdateTime()
        );
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "请上传 PDF 简历");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "上传文件不能超过 10MB");
        }

        String name = file.getOriginalFilename();
        boolean pdfName = name != null && name.toLowerCase().endsWith(".pdf");
        boolean pdfType = "application/pdf".equalsIgnoreCase(file.getContentType());

        if (!pdfName && !pdfType) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "仅支持 PDF 文件");
        }

        try (InputStream input = file.getInputStream()) {
            if (!Arrays.equals(input.readNBytes(PDF_MAGIC.length), PDF_MAGIC)) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "上传文件不是有效的 PDF");
            }
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "无法读取上传文件");
        }
    }

    private void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            log.warn("清理时删除简历文件失败：{}", path, exception);
        }
    }

    private void deleteStoredFileAfterCommit(String filePath) {
        if (!StringUtils.hasText(filePath)) {
            return;
        }
        Path path = Paths.get(filePath).toAbsolutePath().normalize();
        if (!path.startsWith(storagePath)) {
            log.error("拒绝删除存储目录之外的简历文件：{}", path);
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            delete(path);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /**
             * 执行 afterCommit 对应的业务操作。
             */
            @Override
            public void afterCommit() {
                delete(path);
            }
        });
    }

    private void registerRollbackCleanup(Path path) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /**
             * 执行 afterCompletion 对应的业务操作。
             *
             * @param status 方法调用所需的 status 参数
             */
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    delete(path);
                }
            }
        });
    }
}
