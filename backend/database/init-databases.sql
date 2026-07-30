CREATE DATABASE IF NOT EXISTS resume_ai_auth CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS resume_ai_resume CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS resume_ai_interview CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS resume_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON resume_ai_auth.* TO 'resumeai'@'%';
GRANT ALL PRIVILEGES ON resume_ai_resume.* TO 'resumeai'@'%';
GRANT ALL PRIVILEGES ON resume_ai_interview.* TO 'resumeai'@'%';
GRANT ALL PRIVILEGES ON resume_ai.* TO 'resumeai'@'%';
FLUSH PRIVILEGES;
