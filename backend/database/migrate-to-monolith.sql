CREATE DATABASE IF NOT EXISTS resume_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

INSERT IGNORE INTO resume_ai.users
SELECT * FROM resume_ai_auth.users;

INSERT IGNORE INTO resume_ai.resumes
SELECT * FROM resume_ai_resume.resumes;

INSERT IGNORE INTO resume_ai.job_imports
SELECT * FROM resume_ai_resume.job_imports;

INSERT IGNORE INTO resume_ai.interview_records
SELECT * FROM resume_ai_interview.interview_records;

INSERT IGNORE INTO resume_ai.interview_sessions
SELECT * FROM resume_ai_interview.interview_sessions;

INSERT IGNORE INTO resume_ai.interview_turns
SELECT * FROM resume_ai_interview.interview_turns;
