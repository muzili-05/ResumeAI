package com.resumeai.agent.service.evidence;

import com.resumeai.agent.evidence.ResumeEvidenceEntity;
import com.resumeai.agent.evidence.ResumeEvidenceMapper;
import com.resumeai.agent.input.ContentVersionFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 构造并幂等保存稳定的简历证据锚点。
 *
 * <p>当前 A2 由检查点事务调用 {@link #persist(ResumeEvidenceEntity)}；本服务本身
 * 不会在模型调用期间提前写库。</p>
 */
@Service
@RequiredArgsConstructor
public class ResumeEvidenceService {
    private static final int MAX_SOURCE_TEXT_LENGTH = 1_000;

    private final ResumeEvidenceMapper mapper;
    private final ContentVersionFactory versionFactory;

    public ResumeEvidenceEntity createAnchor(
            String ownerUsername,
            Long resumeId,
            String resumeContentVersion,
            String sourceText,
            int sourceStartOffset,
            int sourceEndOffset,
            int sourceLineStart,
            int sourceLineEnd,
            Integer sourcePage,
            LocalDateTime createTime
    ) {
        validate(
                ownerUsername,
                resumeId,
                resumeContentVersion,
                sourceText,
                sourceStartOffset,
                sourceEndOffset,
                sourceLineStart,
                sourceLineEnd,
                sourcePage,
                createTime
        );
        String sourceHash = versionFactory.sha256(sourceText);
        String identity = resumeId
                + "|" + resumeContentVersion
                + "|" + sourceStartOffset
                + "|" + sourceEndOffset
                + "|" + sourceHash;

        ResumeEvidenceEntity entity = new ResumeEvidenceEntity();
        entity.setEvidenceId("ev_" + versionFactory.sha256(identity));
        entity.setOwnerUsername(ownerUsername);
        entity.setResumeId(resumeId);
        entity.setResumeContentVersion(resumeContentVersion);
        entity.setSourceText(sourceText);
        entity.setSourceTextSha256(sourceHash);
        entity.setSourceStartOffset(sourceStartOffset);
        entity.setSourceEndOffset(sourceEndOffset);
        entity.setSourceLineStart(sourceLineStart);
        entity.setSourceLineEnd(sourceLineEnd);
        entity.setSourcePage(sourcePage);
        entity.setCreateTime(createTime);
        return entity;
    }

    /**
     * 在调用方事务中幂等落库，并防止极低概率的摘要碰撞或错误复用。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ResumeEvidenceEntity persist(ResumeEvidenceEntity evidence) {
        Objects.requireNonNull(evidence, "证据不能为空");
        validateEntity(evidence);
        if (mapper.insertIgnore(evidence) == 1) {
            return evidence;
        }
        ResumeEvidenceEntity existing = mapper.findById(evidence.getEvidenceId());
        if (!sameAnchor(existing, evidence)) {
            throw new IllegalStateException(
                    "evidenceId 已存在但原文锚点不一致: " + evidence.getEvidenceId()
            );
        }
        return existing;
    }

    private void validateEntity(ResumeEvidenceEntity evidence) {
        ResumeEvidenceEntity expected = createAnchor(
                evidence.getOwnerUsername(),
                evidence.getResumeId(),
                evidence.getResumeContentVersion(),
                evidence.getSourceText(),
                require(evidence.getSourceStartOffset(), "sourceStartOffset"),
                require(evidence.getSourceEndOffset(), "sourceEndOffset"),
                require(evidence.getSourceLineStart(), "sourceLineStart"),
                require(evidence.getSourceLineEnd(), "sourceLineEnd"),
                evidence.getSourcePage(),
                evidence.getCreateTime()
        );
        if (!Objects.equals(expected.getEvidenceId(), evidence.getEvidenceId())
                || !Objects.equals(expected.getSourceTextSha256(),
                evidence.getSourceTextSha256())) {
            throw new IllegalArgumentException("证据 ID 或原文哈希与锚点内容不一致");
        }
    }

    private void validate(
            String ownerUsername,
            Long resumeId,
            String resumeContentVersion,
            String sourceText,
            int sourceStartOffset,
            int sourceEndOffset,
            int sourceLineStart,
            int sourceLineEnd,
            Integer sourcePage,
            LocalDateTime createTime
    ) {
        if (ownerUsername == null || ownerUsername.isBlank()) {
            throw new IllegalArgumentException("ownerUsername 不能为空");
        }
        if (resumeId == null || resumeId <= 0) {
            throw new IllegalArgumentException("resumeId 必须为正数");
        }
        if (resumeContentVersion == null
                || !resumeContentVersion.matches("rv_[0-9a-f]{64}")) {
            throw new IllegalArgumentException("resumeContentVersion 格式不正确");
        }
        if (sourceText == null || sourceText.isBlank()
                || sourceText.length() > MAX_SOURCE_TEXT_LENGTH) {
            throw new IllegalArgumentException("证据原文长度必须为 1 到 1000 个字符");
        }
        if (sourceStartOffset < 0
                || sourceEndOffset <= sourceStartOffset
                || sourceEndOffset - sourceStartOffset != sourceText.length()) {
            throw new IllegalArgumentException("证据 UTF-16 偏移与原文长度不一致");
        }
        if (sourceLineStart <= 0 || sourceLineEnd < sourceLineStart) {
            throw new IllegalArgumentException("证据行号范围不正确");
        }
        if (sourcePage != null && sourcePage <= 0) {
            throw new IllegalArgumentException("sourcePage 必须为空或正数");
        }
        Objects.requireNonNull(createTime, "createTime 不能为空");
    }

    private boolean sameAnchor(
            ResumeEvidenceEntity first,
            ResumeEvidenceEntity second
    ) {
        return first != null
                && Objects.equals(first.getEvidenceId(), second.getEvidenceId())
                && Objects.equals(first.getOwnerUsername(), second.getOwnerUsername())
                && Objects.equals(first.getResumeId(), second.getResumeId())
                && Objects.equals(first.getResumeContentVersion(),
                second.getResumeContentVersion())
                && Objects.equals(first.getSourceText(), second.getSourceText())
                && Objects.equals(first.getSourceTextSha256(),
                second.getSourceTextSha256())
                && Objects.equals(first.getSourceStartOffset(),
                second.getSourceStartOffset())
                && Objects.equals(first.getSourceEndOffset(),
                second.getSourceEndOffset())
                && Objects.equals(first.getSourceLineStart(),
                second.getSourceLineStart())
                && Objects.equals(first.getSourceLineEnd(),
                second.getSourceLineEnd())
                && Objects.equals(first.getSourcePage(), second.getSourcePage());
    }

    private int require(Integer value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " 不能为空");
        }
        return value;
    }
}
