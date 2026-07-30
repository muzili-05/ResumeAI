package com.resumeai.agent.evidence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 不可变证据锚点的数据访问接口。
 *
 * <p>{@code INSERT IGNORE} 只负责并发幂等；调用方仍会读取既有记录并校验所有字段，
 * 不能把主键冲突误认为内容一定一致。</p>
 */
public interface ResumeEvidenceMapper extends BaseMapper<ResumeEvidenceEntity> {

    @Insert("""
            INSERT IGNORE INTO resume_evidence (
                evidence_id,
                owner_username,
                resume_id,
                resume_content_version,
                source_text,
                source_text_sha256,
                source_start_offset,
                source_end_offset,
                source_line_start,
                source_line_end,
                source_page,
                create_time
            ) VALUES (
                #{evidenceId},
                #{ownerUsername},
                #{resumeId},
                #{resumeContentVersion},
                #{sourceText},
                #{sourceTextSha256},
                #{sourceStartOffset},
                #{sourceEndOffset},
                #{sourceLineStart},
                #{sourceLineEnd},
                #{sourcePage},
                #{createTime}
            )
            """)
    int insertIgnore(ResumeEvidenceEntity entity);

    @Select("""
            SELECT *
            FROM resume_evidence
            WHERE evidence_id = #{evidenceId}
            LIMIT 1
            """)
    ResumeEvidenceEntity findById(@Param("evidenceId") String evidenceId);
}
