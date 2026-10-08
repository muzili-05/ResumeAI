package com.resumeai.resume.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.analysisclient.AnalysisClient;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ApiResponse;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.config.ResumeProcessingProperties;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeStatus;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResumeParsingProcessorTest {
    @TempDir
    private Path tempDir;

    @Test
    void shouldParsePdfPersistResultAndEvictStaleCache() throws Exception {
        ResumeMapper mapper = mock(ResumeMapper.class);
        AnalysisClient analysisClient = mock(AnalysisClient.class);
        ResumeCacheService cacheService = mock(ResumeCacheService.class);
        ResumeEntity entity = processingResume(createTextPdf());
        when(mapper.selectById(42L)).thenReturn(entity);
        when(mapper.updateParsingResultIfProcessing(entity)).thenReturn(1);
        when(analysisClient.parse(any())).thenReturn(ApiResponse.ok(
                new AnalysisModels.ResumeProfile(
                        "Java 后端开发",
                        List.of("Java"),
                        List.of("项目"),
                        List.of("本科"),
                        List.of("Spring Boot"),
                        "LOCAL_DEMO"
                )
        ));

        processor(mapper, analysisClient, cacheService).process(42L);

        assertThat(entity.getStatus()).isEqualTo(ResumeStatus.PARSED.name());
        assertThat(entity.getOriginalText()).contains("Java Spring Boot");
        assertThat(entity.getParsedProfile()).contains("Java 后端开发");
        InOrder order = inOrder(mapper, cacheService);
        order.verify(mapper).updateParsingResultIfProcessing(entity);
        order.verify(cacheService).evictDetail("alice", 42L);
    }

    @Test
    void shouldSkipDuplicateMessageWhenResumeIsAlreadyTerminal() {
        ResumeMapper mapper = mock(ResumeMapper.class);
        AnalysisClient analysisClient = mock(AnalysisClient.class);
        ResumeCacheService cacheService = mock(ResumeCacheService.class);
        ResumeEntity entity = processingResume(tempDir.resolve("not-needed.pdf"));
        entity.setStatus(ResumeStatus.PARSED.name());
        when(mapper.selectById(42L)).thenReturn(entity);

        processor(mapper, analysisClient, cacheService).process(42L);

        verifyNoInteractions(analysisClient, cacheService);
    }

    @Test
    void shouldKeepExtractedTextAndPersistFailureWhenAnalysisFails() throws Exception {
        ResumeMapper mapper = mock(ResumeMapper.class);
        AnalysisClient analysisClient = mock(AnalysisClient.class);
        ResumeCacheService cacheService = mock(ResumeCacheService.class);
        ResumeEntity entity = processingResume(createTextPdf());
        when(mapper.selectById(42L)).thenReturn(entity);
        when(mapper.updateParsingResultIfProcessing(entity)).thenReturn(1);
        when(analysisClient.parse(any()))
                .thenThrow(new IllegalStateException("No fallback available."));

        processor(mapper, analysisClient, cacheService).process(42L);

        assertThat(entity.getStatus()).isEqualTo(ResumeStatus.FAILED.name());
        assertThat(entity.getOriginalText()).contains("Java Spring Boot");
        assertThat(entity.getErrorMessage()).contains("No fallback available");
    }

    private ResumeParsingProcessor processor(
            ResumeMapper mapper,
            AnalysisClient analysisClient,
            ResumeCacheService cacheService
    ) {
        return new ResumeParsingProcessor(
                mapper,
                analysisClient,
                new ObjectMapper().findAndRegisterModules(),
                cacheService,
                new ResumeProcessingProperties()
        );
    }

    private ResumeEntity processingResume(Path filePath) {
        ResumeEntity entity = new ResumeEntity();
        entity.setId(42L);
        entity.setOwnerUsername("alice");
        entity.setFilePath(filePath.toString());
        entity.setStatus(ResumeStatus.PROCESSING.name());
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        return entity;
    }

    private Path createTextPdf() throws Exception {
        Path path = tempDir.resolve("resume.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 720);
                content.showText("Java Spring Boot resume");
                content.endText();
            }
            document.save(path.toFile());
        }
        return path;
    }
}
