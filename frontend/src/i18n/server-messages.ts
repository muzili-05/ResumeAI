/** 后端提示的英文，key 与后端返回的原文一致；带可变数字的不收录，走错误码的通用说明。 */
export const serverMessagesEn: Record<string, string> = {
  // 登录、注册、个人资料
  用户名或密码错误: 'Incorrect username or password',
  用户名已存在: 'That username is already taken',
  用户名不能为空: 'Enter a username',
  '用户名不能超过 64 个字符': 'Username can be at most 64 characters',
  '用户名长度必须在 3 到 64 个字符之间': 'Username must be 3–64 characters',
  '用户名只能包含字母、数字、点、下划线和短横线':
    'Username can only contain letters, numbers, dots, underscores and hyphens',
  密码不能为空: 'Enter a password',
  '密码不能超过 72 个字符': 'Password can be at most 72 characters',
  '密码长度必须在 6 到 72 个字符之间': 'Password must be 6–72 characters',
  '密码解密失败，请刷新页面后重试': 'Could not read the password. Refresh the page and try again',
  邮箱格式不正确: 'Enter a valid email address',
  '邮箱不能超过 128 个字符': 'Email can be at most 128 characters',
  昵称不可为空: 'Enter a nickname',
  昵称不可超过32个字符: 'Nickname can be at most 32 characters',

  // 简历和岗位分析
  '上传文件不能超过 10MB': 'Files can be at most 10 MB',
  '上传文件不是有效的 PDF': 'This file is not a valid PDF',
  '仅支持 PDF 文件': 'Only PDF files are supported',
  '请上传 PDF 简历': 'Upload a PDF resume',
  无法读取上传文件: 'Could not read the uploaded file',
  简历文件保存失败: 'Could not save the resume file',
  简历不存在: 'Resume not found',
  简历尚未解析完成: 'The resume has not been parsed yet',
  '简历尚未解析完成，请稍后重试': 'The resume has not been parsed yet. Try again later',
  只有解析失败的简历才能重新解析: 'Only resumes that failed to parse can be parsed again',
  简历异步解析失败: 'Resume parsing failed',
  'PDF 未提取到文本，可能是扫描版文件': 'No text found in the PDF. It may be a scanned file',
  'AI 任务不存在': 'Analysis not found',
  'AI 任务执行失败': 'The analysis failed',
  'AI 服务暂时不可用': 'The AI service is temporarily unavailable',
  'AI 服务返回无效结果': 'The AI service returned an invalid result',
  只有失败任务可以重新执行: 'Only failed analyses can be run again',
  '任务状态已经变化，请刷新后重试': 'The status has changed. Refresh and try again',
  '岗位 JD 不能为空': 'Enter a job description',
  '岗位 JD 不能超过 20000 个字符': 'The job description can be at most 20,000 characters',

  // 模拟面试
  请选择简历: 'Select a resume',
  面试会话不存在: 'Interview not found',
  该面试已结束: 'This interview has already ended',
  至少回答一道题后才能结束面试: 'Answer at least one question before ending the interview',
  '面试状态已更新，请刷新后重试': 'The interview has changed. Refresh and try again',
  '本题已提交，请刷新后继续': 'This answer was already submitted. Refresh to continue',
  回答不能为空: 'Enter an answer',
  '回答不能超过 10000 个字符': 'The answer can be at most 10,000 characters',
  '回答至少需要包含 10 个有效文字或数字': 'The answer needs at least 10 letters or numbers',

  // 投递记录
  投递记录不存在: 'Application not found',
  '状态只能按“已投 → 面试 → 结束”逐步变更':
    'Status can only move one step at a time: Applied → Interview → Closed',
  公司不能为空: 'Enter a company',
  '公司不能超过 100 个字符': 'Company can be at most 100 characters',
  岗位不能为空: 'Enter a job title',
  '岗位不能超过 100 个字符': 'Job title can be at most 100 characters',
  投递时间不能为空: 'Select the date you applied',

  // 知识库
  文档不存在: 'Document not found',
  '文档正在处理，完成后才能删除': 'This document is still processing. Delete it once it finishes',
  文件是空的: 'This file is empty',
  '没有提取到文字，扫描版 PDF 暂不支持': 'No text found. Scanned PDFs are not supported',
  '文字不能超过 10 万字，请拆成几份再上传':
    'Text can be at most 100,000 characters. Split the file and upload the parts',
  '文件名不能超过 255 个字符': 'File name can be at most 255 characters',
  '只支持 .md 和 .pdf 文件': 'Only .md and .pdf files are supported',
  '文件不是 UTF-8 编码，请转换后再上传': 'This file is not UTF-8. Convert it and upload again',
  '无法读取这个文件，可能已损坏或加了密码':
    'Could not read this file. It may be damaged or password-protected',
  '文档里只有标题或链接，没有可检索的正文':
    'This document only has headings or links, with no text to search',
}

/** 原文没收录时，按错误码给一句通用英文。 */
export const errorCodesEn: Record<string, string> = {
  BUSINESS_ERROR: 'The request could not be completed',
  VALIDATION_FAILED: 'Some of the information is not valid',
  FILE_TOO_LARGE: 'The file is too large',
  INVALID_CREDENTIALS: 'Incorrect username or password',
  UNAUTHORIZED: 'Your session has expired. Log in again',
  ACCESS_DENIED: 'You do not have access to this',
  RESOURCE_NOT_FOUND: 'Not found',
  USERNAME_ALREADY_EXISTS: 'That username is already taken',
  RESOURCE_STATE_CONFLICT: 'This cannot be done in the current status',
  DUPLICATE_SUBMISSION: 'This was already submitted',
  RATE_LIMITED: 'Too many requests. Try again later',
  RATE_LIMIT_BACKEND_UNAVAILABLE: 'The service is busy. Try again later',
  LOGIN_SESSION_UNAVAILABLE: 'The login service is temporarily unavailable. Try again later',
  UPSTREAM_SERVICE_ERROR: 'The AI service is temporarily unavailable',
  AI_SERVICE_BUSY: 'The AI service is busy. Try again later',
  INTERNAL_ERROR: 'Something went wrong on the server',
}
