package com.resumeai.resume.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.analysisclient.AnalysisClient;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.config.ResumeProcessingProperties;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.model.ResumeStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.time.LocalDateTime;

/**
 * 执行单个简历任务的 PDF 文本提取、AI 分析和结果持久化。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResumeParsingProcessor {
    private final ResumeMapper mapper;
    private final AnalysisClient analysisClient;
    private final ObjectMapper objectMapper;
    private final ResumeCacheService cacheService;
    private final ResumeProcessingProperties processingProperties;

    public void process(Long resumeId) {
        long startedAt = System.nanoTime();
        ResumeEntity entity = mapper.selectById(resumeId);
        if (entity == null) {
            log.warn("Skipping RabbitMQ task because resume no longer exists: resumeId={}", resumeId);
            return;
        }
        if (!ResumeStatus.PROCESSING.name().equals(entity.getStatus())) {
            log.info(
                    "Skipping duplicate RabbitMQ task: resumeId={}, status={}",
                    resumeId,
                    entity.getStatus()
            );
            return;
        }

        try {
            parseAndAnalyze(entity);
        } catch (Exception exception) {
            entity.setStatus(ResumeStatus.FAILED.name());
            entity.setErrorMessage(shortMessage(exception));
            log.warn("Resume parsing failed: resumeId={}, reason={}", entity.getId(), exception.getMessage());
        }

        entity.setUpdateTime(LocalDateTime.now());
        int updated = mapper.updateParsingResultIfProcessing(entity);
        if (updated == 0) {
            log.warn("Parsing result was discarded because resume state changed: resumeId={}", entity.getId());
            return;
        }
        cacheService.evictDetail(entity.getOwnerUsername(), entity.getId());
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "Resume parsing finished: resumeId={}, status={}, elapsedMs={}",
                entity.getId(),
                entity.getStatus(),
                elapsedMs
        );
    }

    private void parseAndAnalyze(ResumeEntity entity) throws Exception {
        if (!StringUtils.hasText(entity.getFilePath())) {
            throw new IllegalStateException("简历文件路径为空");
        }
        Path filePath = Path.of(entity.getFilePath()).toAbsolutePath().normalize();
        try (PDDocument document = Loader.loadPDF(filePath.toFile())) {
            if (document.getNumberOfPages() > processingProperties.getMaxPages()) {
                throw new IllegalStateException(
                        "PDF 页数不能超过 " + processingProperties.getMaxPages() + " 页"
                );
            }
            String text = new PDFTextStripper().getText(document).trim();
            if (text.isBlank()) {
                throw new IllegalStateException("PDF 未提取到文本，可能是扫描版文件");
            }
            if (text.length() > processingProperties.getMaxExtractedChars()) {
                throw new IllegalStateException(
                        "PDF 文本不能超过 " + processingProperties.getMaxExtractedChars() + " 个字符"
                );
            }

            // 即使后续 AI 调用失败，也保留已经成功提取的 PDF 文本。
            entity.setOriginalText(text);
            String analysisText = text.length() <= processingProperties.getAiInputChars()
                    ? text
                    : text.substring(0, processingProperties.getAiInputChars());
            var response = analysisClient.parse(new AnalysisModels.ResumeParseRequest(analysisText));
            if (response == null || !response.success() || response.data() == null) {
                String message = response == null || response.message() == null
                        ? "分析服务无响应"
                        : response.message();
                throw new IllegalStateException(message);
            }
            entity.setParsedProfile(objectMapper.writeValueAsString(response.data()));
            entity.setStatus(ResumeStatus.PARSED.name());
            entity.setErrorMessage(null);
        }
    }

    private String shortMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "简历异步解析失败";
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
