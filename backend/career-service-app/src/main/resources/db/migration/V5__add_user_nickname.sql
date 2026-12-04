-- 用 SCHEMA_INIT_MODE 执行 monolith-schema.sql 建出的库已经带有 nickname，所以先检查列是否存在再加。
SET @has_user_nickname_v5 = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'users'
      AND column_name = 'nickname'
);
SET @add_user_nickname_v5 = IF(
    @has_user_nickname_v5 = 0,
    'ALTER TABLE users ADD COLUMN nickname VARCHAR(32) NULL AFTER email',
    'SELECT 1'
);
PREPARE add_user_nickname_v5_stmt FROM @add_user_nickname_v5;
EXECUTE add_user_nickname_v5_stmt;
DEALLOCATE PREPARE add_user_nickname_v5_stmt;
