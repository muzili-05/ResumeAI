package com.resumeai.resume.cache;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 在数据库提交后清理详情缓存；无事务同步时立即清理。 */
@Component
@RequiredArgsConstructor
public class ResumeCacheInvalidator {
    private final ResumeCacheService cacheService;

    public void evictDetailAfterCommit(String username, Long resumeId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cacheService.evictDetail(username, resumeId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cacheService.evictDetail(username, resumeId);
            }
        });
    }
}
