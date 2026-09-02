-- V1 已在早期环境执行后，interview_turns 才新增了 evaluation_source。
-- Flyway 不会重放已成功的 V1，因此必须用新的版本化迁移修复已有数据库。
SET @has_interview_evaluation_source_v3 = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'interview_turns'
      AND column_name = 'evaluation_source'
);
SET @add_interview_evaluation_source_v3 = IF(
    @has_interview_evaluation_source_v3 = 0,
    'ALTER TABLE interview_turns ADD COLUMN evaluation_source VARCHAR(32) NOT NULL DEFAULT ''UNKNOWN'' AFTER improvements',
    'SELECT 1'
);
PREPARE add_interview_evaluation_source_v3_stmt FROM @add_interview_evaluation_source_v3;
EXECUTE add_interview_evaluation_source_v3_stmt;
DEALLOCATE PREPARE add_interview_evaluation_source_v3_stmt;
