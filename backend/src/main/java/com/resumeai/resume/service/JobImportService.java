package com.resumeai.resume.service;

import com.resumeai.resume.dto.BrowserJobImportRequest;
import com.resumeai.resume.model.ImportedJob;

import java.util.List;
import java.util.Optional;

/**
 * JobImportService 定义对应领域对外暴露的业务能力。
 */
public interface JobImportService {
    /**
     * 保存浏览器脚本从当前职位页面提取的岗位信息。
     *
     * @param importToken 浏览器导入令牌
     * @param request 岗位标题、公司、JD 和来源地址
     * @return 保存后的岗位
     */
    ImportedJob importFromBrowser(String importToken, BrowserJobImportRequest request);

    /**
     * 查询当前用户导入的岗位列表。
     *
     * @param username 当前用户名
     * @return 按导入时间排列的岗位列表
     */
    List<ImportedJob> list(String username);

    /**
     * 查询当前用户拥有的指定岗位。
     *
     * @param id 岗位编号
     * @param username 当前用户名
     * @return 找到时返回岗位信息
     */
    Optional<ImportedJob> findById(Long id, String username);
}
