package com.resumeai.knowledge.service;

import com.resumeai.common.exception.BusinessException;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.knowledge.dto.KnowledgeUpload;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** 校验上传的文档并提取文字。 */
@Component
public class KnowledgeTextExtractor {
    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final int MAX_FILENAME_LENGTH = 255;
    /** 约 100 个片段，CPU 向量化要 5 分钟左右；再长会超过 ai.runtime.knowledge-timeout-ms。 */
    private static final int MAX_TEXT_LENGTH = 100_000;

    /** 返回校验通过的文件名、大小和文字，不合格时直接报错。 */
    public KnowledgeUpload extract(MultipartFile file) {
        if (file.isEmpty()) throw invalid("文件是空的");
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "上传文件不能超过 10MB");
        }
        String filename = filename(file);
        String text = read(file, filename).strip();
        if (text.isEmpty()) throw invalid("没有提取到文字，扫描版 PDF 暂不支持");
        if (text.length() > MAX_TEXT_LENGTH) {
            throw invalid("文字不能超过 " + MAX_TEXT_LENGTH / 10_000 + " 万字，请拆成几份再上传");
        }
        return new KnowledgeUpload(filename, file.getSize(), text);
    }

    /** 取文件名，去掉浏览器可能带上的路径。 */
    private String filename(MultipartFile file) {
        String original = file.getOriginalFilename();
        String filename = original == null ? null : StringUtils.getFilename(StringUtils.cleanPath(original));
        if (!StringUtils.hasText(filename)) throw invalid("缺少文件名");
        if (filename.length() > MAX_FILENAME_LENGTH) throw invalid("文件名不能超过 " + MAX_FILENAME_LENGTH + " 个字符");
        return filename;
    }

    /** 按扩展名选择读取方式。 */
    private String read(MultipartFile file, String filename) {
        String extension = String.valueOf(StringUtils.getFilenameExtension(filename)).toLowerCase(Locale.ROOT);
        try {
            return switch (extension) {
                case "md" -> StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
                case "pdf" -> readPdf(file.getBytes());
                default -> throw invalid("只支持 .md 和 .pdf 文件");
            };
        } catch (CharacterCodingException exception) {
            throw invalid("文件不是 UTF-8 编码，请转换后再上传");
        } catch (IOException exception) {
            throw invalid("无法读取这个文件，可能已损坏或加了密码");
        }
    }

    /** 提取 PDF 里的文字。 */
    private String readPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(document);
        }
    }

    /** 参数校验错误。 */
    private BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, message);
    }
}
