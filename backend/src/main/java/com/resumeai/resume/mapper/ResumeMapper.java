package com.resumeai.resume.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.resume.entity.ResumeEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * ResumeMapper 提供对应实体的 MyBatis-Plus 数据访问能力。
 */
public interface ResumeMapper extends BaseMapper<ResumeEntity> {
    /** 只有仍处于 PROCESSING 的记录才能接收解析终态，避免迟到消费者覆盖新状态。 */
    @Update("""
            UPDATE resumes
            SET original_text = #{entity.originalText},
                parsed_profile = #{entity.parsedProfile},
                status = #{entity.status},
                error_message = #{entity.errorMessage},
                update_time = #{entity.updateTime}
            WHERE id = #{entity.id}
              AND status = 'PROCESSING'
            """)
    int updateParsingResultIfProcessing(@Param("entity") ResumeEntity entity);

    /** Outbox 终止失败只能把尚未开始/完成解析的记录推进到 FAILED。 */
    @Update("""
            UPDATE resumes
            SET status = 'FAILED',
                error_message = #{errorMessage},
                update_time = #{now}
            WHERE id = #{resumeId}
              AND status = 'PROCESSING'
            """)
    int markProcessingFailed(
            @Param("resumeId") Long resumeId,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );
}
