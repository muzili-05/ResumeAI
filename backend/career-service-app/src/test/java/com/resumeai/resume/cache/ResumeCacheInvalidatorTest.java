package com.resumeai.resume.cache;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ResumeCacheInvalidatorTest {
    private final ResumeCacheService cache = mock(ResumeCacheService.class);
    private final ResumeCacheInvalidator invalidator = new ResumeCacheInvalidator(cache);
    // 使用 Spring 真实的事务同步生命周期，无需数据库或 Redis。
    private final TransactionTemplate transaction = new TransactionTemplate(new AbstractPlatformTransactionManager() {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, TransactionDefinition definition) {}
        @Override protected void doCommit(DefaultTransactionStatus status) {}
        @Override protected void doRollback(DefaultTransactionStatus status) {}
    });

    @Test
    void shouldEvictImmediatelyWithoutTransaction() {
        invalidator.evictDetailAfterCommit("alice", 42L);

        verify(cache).evictDetail("alice", 42L);
    }

    @Test
    void shouldEvictOnlyAfterCommit() {
        transaction.executeWithoutResult(status -> {
            invalidator.evictDetailAfterCommit("alice", 42L);
            verifyNoInteractions(cache);
        });

        verify(cache).evictDetail("alice", 42L);
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }

    @Test
    void shouldNotEvictOnRollback() {
        transaction.executeWithoutResult(status -> {
            invalidator.evictDetailAfterCommit("alice", 42L);
            status.setRollbackOnly();
        });

        verifyNoInteractions(cache);
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }
}
