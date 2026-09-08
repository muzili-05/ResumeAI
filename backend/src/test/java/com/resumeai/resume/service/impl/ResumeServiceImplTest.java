package com.resumeai.resume.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResumeServiceImplTest {

    @Mock
    private ResumeMapper mapper;

    @Mock
    private OutboxService outboxService;

    @Mock
    private ResumeCacheService cacheService;

    @TempDir
    private Path storagePath;

    private ResumeServiceImpl service;

    @BeforeAll
    static void initializeMybatisMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace("com.resumeai.resume.mapper.ResumeMapper");
        TableInfoHelper.initTableInfo(assistant, ResumeEntity.class);
    }

    @BeforeEach
    void setUp() {
        service = new ResumeServiceImpl(
                outboxService, cacheService, new ResumeCacheInvalidator(cacheService), storagePath.toString());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void shouldPageOnlyCurrentUsersMatchingResumesInStableOrder() {
        ResumeEntity entity = resume(101L, "Java后端.pdf", "alice");
        doAnswer(invocation -> {
            IPage<ResumeEntity> requestedPage = invocation.getArgument(0);
            requestedPage.setRecords(List.of(entity));
            requestedPage.setTotal(12L);
            return requestedPage;
        }).when(mapper).selectPage(any(IPage.class), any(Wrapper.class));

        ResumeQuery query = new ResumeQuery();
        query.setPage(2);
        query.setSize(5);
        query.setStatus(ResumeStatus.PARSED);
        query.setKeyword("  Java  ");

        PageResponse<ResumeDetail> result = service.page("alice", query);

        ArgumentCaptor<IPage> pageCaptor = ArgumentCaptor.forClass(IPage.class);
        ArgumentCaptor<Wrapper> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectPage(pageCaptor.capture(), wrapperCaptor.capture());

        IPage<?> requestedPage = pageCaptor.getValue();
        LambdaQueryWrapper<ResumeEntity> wrapper =
                (LambdaQueryWrapper<ResumeEntity>) wrapperCaptor.getValue();
        String sql = wrapper.getSqlSegment().replaceAll("\\s+", " ");
        Map<String, Object> parameters = wrapper.getParamNameValuePairs();

        assertThat(requestedPage.getCurrent()).isEqualTo(2L);
        assertThat(requestedPage.getSize()).isEqualTo(5L);
        assertThat(sql)
                .contains("owner_username")
                .contains("status")
                .contains("original_filename")
                .contains("ORDER BY create_time DESC,id DESC");
        assertThat(wrapper.getSqlSelect())
                .doesNotContain("original_text")
                .contains("parsed_profile")
                .contains("status");
        assertThat(parameters.values()).contains("alice", "PARSED", "%Java%");
        assertThat(result.total()).isEqualTo(12L);
        assertThat(result.totalPages()).isEqualTo(3L);
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.size()).isEqualTo(5);
        assertThat(result.items()).singleElement().extracting(ResumeDetail::id).isEqualTo(101L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void shouldRequireIdAndOwnerWhenLoadingResumeDetail() {
        when(cacheService.getDetail("alice", 42L)).thenReturn(Optional.empty());
        when(mapper.selectOne(any(Wrapper.class), eq(false)))
                .thenReturn(resume(42L, "backend.pdf", "alice"));

        assertThat(service.findById(42L, "alice"))
                .isPresent()
                .get()
                .extracting(ResumeDetail::id)
                .isEqualTo(42L);

        ArgumentCaptor<Wrapper> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(wrapperCaptor.capture(), eq(false));
        LambdaQueryWrapper<ResumeEntity> wrapper =
                (LambdaQueryWrapper<ResumeEntity>) wrapperCaptor.getValue();

        assertThat(wrapper.getSqlSegment())
                .contains("id")
                .contains("owner_username")
                .contains("LIMIT 1");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(42L, "alice");
        verify(cacheService).putDetail(eq("alice"), any(ResumeDetail.class));
    }

    @Test
    void shouldReturnCachedTerminalDetailWithoutQueryingMySql() {
        ResumeDetail cached = detail(42L, ResumeStatus.PARSED);
        when(cacheService.getDetail("alice", 42L)).thenReturn(Optional.of(cached));

        assertThat(service.findById(42L, "alice")).contains(cached);

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldNotCacheProcessingDetail() {
        when(cacheService.getDetail("alice", 42L)).thenReturn(Optional.empty());
        ResumeEntity processing = resume(42L, "backend.pdf", "alice");
        processing.setStatus(ResumeStatus.PROCESSING.name());
        when(mapper.selectOne(any(Wrapper.class), eq(false))).thenReturn(processing);

        assertThat(service.findById(42L, "alice")).isPresent();

        org.mockito.Mockito.verify(cacheService, org.mockito.Mockito.never())
                .putDetail(any(), any());
    }

    @Test
    void shouldDeleteOnlyOwnersResumeAndRemoveItsStoredPdf() throws IOException {
        Path pdf = Files.writeString(storagePath.resolve("42.pdf"), "%PDF-1.4 test");
        ResumeEntity entity = resume(42L, "backend.pdf", "alice");
        entity.setFilePath(pdf.toString());
        when(mapper.selectOne(any(Wrapper.class), eq(false))).thenReturn(entity);
        when(mapper.deleteById(42L)).thenReturn(1);

        service.delete(42L, "alice");

        assertThat(pdf).doesNotExist();
        verify(cacheService).evictDetail("alice", 42L);
        verify(mapper).deleteById(42L);
    }

    @Test
    void shouldEvictDeletedResumeCacheOnlyAfterTransactionCommit() {
        ResumeEntity entity = resume(42L, "backend.pdf", "alice");
        when(mapper.selectOne(any(Wrapper.class), eq(false))).thenReturn(entity);
        when(mapper.deleteById(42L)).thenReturn(1);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.delete(42L, "alice");
            org.mockito.Mockito.verify(cacheService, org.mockito.Mockito.never())
                    .evictDetail(any(), any());

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            verify(cacheService).evictDetail("alice", 42L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void shouldRejectEmptyFile() {
        MultipartFile file = new MockMultipartFile(
                "file",
                "empty.pdf",
                "application/pdf",
                new byte[0]
        );

        assertThatThrownBy(() -> service.upload(file, "alice"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("请上传 PDF 简历");
    }

    @Test
    void shouldRejectFileWithoutPdfSignature() {
        MultipartFile file = new MockMultipartFile(
                "file",
                "fake.pdf",
                "application/pdf",
                "not a pdf".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> service.upload(file, "alice"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("上传文件不是有效的 PDF");
    }

    @Test
    void shouldRejectFileAboveMaximumSize() {
        MultipartFile file = org.mockito.Mockito.mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(10L * 1024 * 1024 + 1L);

        assertThatThrownBy(() -> service.upload(file, "alice"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("上传文件不能超过 10MB");
    }

    @Test
    void shouldDeleteStoredFileWhenTransactionCompletionFails() throws IOException {
        when(mapper.insert(any(ResumeEntity.class))).thenAnswer(invocation -> {
            ResumeEntity entity = invocation.getArgument(0);
            entity.setId(88L);
            return 1;
        });
        MultipartFile file = new MockMultipartFile(
                "file",
                "resume.pdf",
                "application/pdf",
                "%PDF-1.4 test".getBytes(StandardCharsets.US_ASCII)
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.upload(file, "alice");
            assertThat(storedFileCount()).isEqualTo(1L);
            verify(outboxService).enqueueResumeParsing(88L);

            List<TransactionSynchronization> synchronizations =
                    TransactionSynchronizationManager.getSynchronizations();
            assertThat(synchronizations).hasSize(1);
            synchronizations.forEach(synchronization ->
                    synchronization.afterCompletion(TransactionSynchronization.STATUS_UNKNOWN));

            assertThat(storedFileCount()).isZero();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private ResumeEntity resume(Long id, String originalFilename, String ownerUsername) {
        LocalDateTime now = LocalDateTime.now();
        ResumeEntity entity = new ResumeEntity();
        entity.setId(id);
        entity.setOwnerUsername(ownerUsername);
        entity.setOriginalFilename(originalFilename);
        entity.setStoredFilename(id + ".pdf");
        entity.setStatus(ResumeStatus.PARSED.name());
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        return entity;
    }

    private ResumeDetail detail(Long id, ResumeStatus status) {
        LocalDateTime now = LocalDateTime.now();
        return new ResumeDetail(
                id,
                "resume.pdf",
                id + ".pdf",
                "Java Spring Boot",
                "{}",
                status,
                null,
                now,
                now
        );
    }

    private long storedFileCount() throws IOException {
        try (var files = Files.list(storagePath)) {
            return files.count();
        }
    }
}
