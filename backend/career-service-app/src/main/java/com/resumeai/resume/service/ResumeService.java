package com.resumeai.resume.service;

import com.resumeai.common.api.PageResponse;
import com.resumeai.resume.dto.ResumeQuery;
import com.resumeai.resume.model.ResumeDetail;
import org.springframework.security.core.Authentication;
import org.springframework.web.multipart.MultipartFile;

import java.util.Optional;

/**
 * ResumeService 定义对应领域对外暴露的业务能力。
 */
public interface ResumeService {
    /**
     * 校验并保存用户上传的 PDF 简历。
     *
     * @param file PDF 文件
     * @param username 当前用户名
     * @return 新建的简历详情
     */
    ResumeDetail upload(MultipartFile file, String username);

    /**
     * 删除当前用户的简历记录和原始文件。
     *
     * @param id 简历编号
     * @param username 当前用户名
     */
    void delete(Long id, String username);

    /**
     * 按条件分页查询当前用户的简历。
     *
     * @param username 当前用户名
     * @param query 分页和状态条件
     * @return 简历分页结果
     */
    PageResponse<ResumeDetail> page(String username, ResumeQuery query);

    /**
     * 查询当前用户拥有的指定简历。
     *
     * @param id 简历编号
     * @param username 当前用户名
     * @return 找到时返回简历详情
     */
    Optional<ResumeDetail> findById(Long id, String username);

    /**
     * 把当前用户解析失败的简历重新放进解析队列。
     *
     * @param id 简历编号
     * @param username 当前用户名
     * @return 重置为解析中后的简历详情
     */
    ResumeDetail reparse(Long id, String username);
}
