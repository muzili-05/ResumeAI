package com.resumeai.agent.model;

import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.HumanConfirmationMapper;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AgentA4PersistenceSchemaTest {

    @Test
    void shouldStoreCompositeFactGateResultSourceWithoutTruncation()
            throws IOException {
        assertThat(schema()).contains(
                "result_source VARCHAR(64)",
                "@ai_job_result_source_size",
                "ALTER TABLE ai_jobs MODIFY COLUMN result_source VARCHAR(64) NULL"
        );
    }

    @Test
    void shouldDefineVersionedOwnedConfirmationRowsAndStateConstraints()
            throws IOException {
        String schema = schema();

        assertThat(schema).contains(
                "CREATE TABLE IF NOT EXISTS human_confirmations",
                "assessment_artifact_id BIGINT NOT NULL",
                "owner_username VARCHAR(64) NOT NULL",
                "claim_id VARCHAR(70) NOT NULL",
                "claim_text_sha256 CHAR(64) NOT NULL",
                "options_json JSON NOT NULL",
                "answer_json JSON",
                "status VARCHAR(24) NOT NULL",
                "version INT NOT NULL DEFAULT 1",
                "CHECK (status IN ('PENDING', 'ANSWERED', 'CANCELLED'))",
                "UNIQUE KEY uk_human_confirmation_claim (run_id, claim_id)",
                "FOREIGN KEY (assessment_artifact_id)",
                "REFERENCES agent_artifacts(id) ON DELETE RESTRICT"
        );
    }

    @Test
    void shouldFenceThreeLayerWaitingUpdatesByCurrentExecutionState()
            throws NoSuchMethodException {
        String stepWaiting = updateSql(
                AgentStepMapper.class,
                "markWaitingHuman",
                Long.class,
                String.class,
                String.class,
                Long.class,
                long.class,
                LocalDateTime.class
        );
        String runWaiting = updateSql(
                AgentRunMapper.class,
                "markWaitingHuman",
                Long.class,
                int.class,
                LocalDateTime.class
        );
        String jobWaiting = updateSql(
                AiJobMapper.class,
                "markWaitingHuman",
                Long.class,
                String.class,
                LocalDateTime.class
        );

        assertThat(stepWaiting).contains(
                "status = 'WAITING_HUMAN'",
                "WHERE id = #{id}",
                "AND status = 'RUNNING'",
                "AND execution_token = #{executionToken}"
        );
        assertThat(runWaiting).contains(
                "status = 'WAITING_HUMAN'",
                "AND status = 'RUNNING'",
                "AND checkpoint_step_no = #{expectedCheckpoint}"
        );
        assertThat(jobWaiting).contains(
                "status = 'WAITING_HUMAN'",
                "execution_token = NULL",
                "AND status = 'RUNNING'",
                "AND execution_token = #{executionToken}"
        );
    }

    @Test
    void waitingJobsMustNotBeReturnedByPendingDispatcherOrLeaseRecovery()
            throws NoSuchMethodException {
        String pending = selectSql(
                AiJobMapper.class,
                "findPendingIds",
                int.class
        );
        String leaseRecovery = selectSql(
                AiJobMapper.class,
                "findReadyControlledRunIds",
                int.class
        );

        assertThat(pending)
                .contains("WHERE status = 'PENDING'")
                .doesNotContain("WAITING_HUMAN");
        assertThat(leaseRecovery)
                .contains(
                        "run.status = 'RUNNING'",
                        "WHERE job.status = 'RUNNING'"
                )
                .doesNotContain("run.status = 'WAITING_HUMAN'");
    }

    @Test
    void cancellationMustConvergeWaitingRunStepAndJob() throws Exception {
        assertThat(updateSql(
                AgentRunMapper.class,
                "cancelOwned",
                Long.class,
                String.class,
                LocalDateTime.class
        )).contains("WAITING_HUMAN");
        assertThat(updateSql(
                AgentStepMapper.class,
                "cancelUnfinished",
                Long.class,
                LocalDateTime.class
        )).contains("WAITING_HUMAN");
        assertThat(updateSql(
                AiJobMapper.class,
                "markCancelled",
                Long.class,
                LocalDateTime.class
        )).contains("WAITING_HUMAN");
    }

    @Test
    void resumeMustBeVersionFencedAndExtendDatabaseOwnedDeadline()
            throws Exception {
        assertThat(updateSql(
                AgentStepMapper.class,
                "resumeWaitingHuman",
                Long.class,
                Long.class,
                Long.class,
                LocalDateTime.class
        )).contains(
                "status = 'PENDING'",
                "status = 'WAITING_HUMAN'",
                "output_artifact_id = #{assessmentArtifactId}",
                "execution_token IS NULL"
        );
        assertThat(updateSql(
                AgentRunMapper.class,
                "resumeWaitingHuman",
                Long.class,
                String.class,
                int.class,
                LocalDateTime.class
        )).contains(
                "status = 'RUNNING'",
                "workflow_version = 'career-fact-human-v4'",
                "status = 'WAITING_HUMAN'",
                "checkpoint_step_no = #{expectedCheckpoint}"
        );
        assertThat(updateSql(
                AiJobMapper.class,
                "resumeWaitingHuman",
                Long.class,
                String.class,
                LocalDateTime.class
        )).contains(
                "status = 'PENDING'",
                "owner_username = #{username}",
                "status = 'WAITING_HUMAN'",
                "execution_token IS NULL"
        );
        assertThat(updateSql(
                AgentRunPolicyMapper.class,
                "extendDeadlineForHumanWait",
                Long.class,
                LocalDateTime.class,
                LocalDateTime.class
        )).contains(
                "TIMESTAMPDIFF",
                "#{waitStartedAt}",
                "#{now}",
                "trace_revision = policy.trace_revision + 1",
                "run.status = 'WAITING_HUMAN'"
        );
    }

    @Test
    void answerMustFenceOwnershipAssessmentStatusAndOptimisticVersion()
            throws Exception {
        assertThat(updateSql(
                HumanConfirmationMapper.class,
                "answerPending",
                Long.class,
                Long.class,
                String.class,
                Long.class,
                int.class,
                String.class,
                LocalDateTime.class
        )).contains(
                "status = 'ANSWERED'",
                "version = version + 1",
                "owner_username = #{username}",
                "assessment_artifact_id = #{assessmentArtifactId}",
                "status = 'PENDING'",
                "version = #{expectedVersion}",
                "answer_json IS NULL",
                "answered_by IS NULL",
                "answered_time IS NULL"
        );
    }

    private String schema() throws IOException {
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "db/monolith-schema.sql"
        )) {
            if (stream == null) {
                throw new IllegalStateException("找不到 monolith-schema.sql");
            }
            return new String(
                    stream.readAllBytes(),
                    StandardCharsets.UTF_8
            );
        }
    }

    private String updateSql(
            Class<?> mapper,
            String method,
            Class<?>... parameterTypes
    ) throws NoSuchMethodException {
        return String.join(
                "\n",
                mapper.getMethod(method, parameterTypes)
                        .getAnnotation(Update.class)
                        .value()
        );
    }

    private String selectSql(
            Class<?> mapper,
            String method,
            Class<?>... parameterTypes
    ) throws NoSuchMethodException {
        return String.join(
                "\n",
                mapper.getMethod(method, parameterTypes)
                        .getAnnotation(Select.class)
                        .value()
        );
    }
}
