package com.resumeai.common.api;

import java.util.List;

/**
 * REST 接口统一的分页返回结构，不暴露持久层框架的分页类型。
 */
public record PageResponse<T>(
        List<T> items,
        long total,
        long totalPages,
        int page,
        int size
) {
    /**
     * 防御性复制分页内容，避免响应创建后被外部集合修改。
     *
     * @param items 当前页数据
     * @param total 总记录数
     * @param totalPages 总页数
     * @param page 当前页码
     * @param size 每页数量
     */
    public PageResponse {
        items = List.copyOf(items);
    }
}
