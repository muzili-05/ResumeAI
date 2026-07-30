package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.HumanConfirmationEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** A4 人工确认的条件查询和取消收敛。 */
public interface HumanConfirmationMapper
        extends BaseMapper<HumanConfirmationEntity> {

    @Select("""
            SELECT *
            FROM human_confirmations
            WHERE run_id = #{runId}
              AND step_id = #{stepId}
            ORDER BY claim_type, claim_index, id
            """)
    List<HumanConfirmationEntity> findByRunAndStep(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId
    );

    @Select("""
            SELECT *
            FROM human_confirmations
            WHERE run_id = #{runId}
              AND step_id = #{stepId}
            ORDER BY claim_type, claim_index, id
            FOR UPDATE
            """)
    List<HumanConfirmationEntity> findByRunAndStepForUpdate(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId
    );

    @Select("""
            SELECT *
            FROM human_confirmations
            WHERE run_id = #{runId}
              AND owner_username = #{username}
            ORDER BY step_id, claim_type, claim_index, id
            """)
    List<HumanConfirmationEntity> findOwnedByRun(
            @Param("runId") Long runId,
            @Param("username") String username
    );

    @Select("""
            SELECT *
            FROM human_confirmations
            WHERE id = #{id}
              AND run_id = #{runId}
              AND owner_username = #{username}
            LIMIT 1
            FOR UPDATE
            """)
    HumanConfirmationEntity findOwnedByIdForUpdate(
            @Param("runId") Long runId,
            @Param("id") Long id,
            @Param("username") String username
    );

    @Select("SELECT CURRENT_TIMESTAMP(6)")
    LocalDateTime currentDatabaseTime();

    @Update("""
            UPDATE human_confirmations
            SET answer_json = #{answerJson},
                status = 'ANSWERED',
                version = version + 1,
                answered_by = #{username},
                answered_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND run_id = #{runId}
              AND owner_username = #{username}
              AND assessment_artifact_id = #{assessmentArtifactId}
              AND status = 'PENDING'
              AND version = #{expectedVersion}
              AND answer_json IS NULL
              AND answered_by IS NULL
              AND answered_time IS NULL
            """)
    int answerPending(
            @Param("id") Long id,
            @Param("runId") Long runId,
            @Param("username") String username,
            @Param("assessmentArtifactId") Long assessmentArtifactId,
            @Param("expectedVersion") int expectedVersion,
            @Param("answerJson") String answerJson,
            @Param("now") LocalDateTime now
    );

    @Select("""
            SELECT COUNT(*)
            FROM human_confirmations
            WHERE run_id = #{runId}
              AND step_id = #{stepId}
              AND status = 'PENDING'
            """)
    int countPending(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId
    );

    @Update("""
            UPDATE human_confirmations
            SET status = 'CANCELLED',
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status = 'PENDING'
            """)
    int cancelPendingByRun(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );
}
