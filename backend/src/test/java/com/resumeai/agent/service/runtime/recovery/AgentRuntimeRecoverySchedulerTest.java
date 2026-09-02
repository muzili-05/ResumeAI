package com.resumeai.agent.service.runtime.recovery;

import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentRuntimeRecoverySchedulerTest {
    private AiJobMapper jobMapper;
    private AgentRunMapper runMapper;
    private AgentCheckpointService checkpointService;
    private AgentLeaseRecoveryService leaseRecoveryService;
    private AiJobProperties properties;
    private AgentRuntimeRecoveryScheduler scheduler;

    @BeforeEach
    void setUp() {
        jobMapper = mock(AiJobMapper.class);
        runMapper = mock(AgentRunMapper.class);
        checkpointService = mock(AgentCheckpointService.class);
        leaseRecoveryService = mock(AgentLeaseRecoveryService.class);
        properties = new AiJobProperties();
        properties.setDispatchBatchSize(5);
        properties.setStaleAfterMs(2_000);
        scheduler = new AgentRuntimeRecoveryScheduler(
                jobMapper,
                runMapper,
                properties,
                checkpointService,
                leaseRecoveryService
        );
    }

    @Test
    void shouldRecoverDeadlineLeaseAndIdleClaimCandidates() {
        when(runMapper.findExpiredControlledIds(5))
                .thenReturn(List.of(11L));
        when(jobMapper.findReadyControlledRunIds(5))
                .thenReturn(List.of(12L));
        when(runMapper.findStaleIdleControlledIds(any(), eq(5)))
                .thenReturn(List.of(13L));
        when(leaseRecoveryService.requeueStaleIdleJob(
                eq(13L),
                any(LocalDateTime.class),
                any(LocalDateTime.class)
        )).thenReturn(true);

        scheduler.recover();

        verify(checkpointService).expireControlledRunFromScheduler(11L);
        verify(leaseRecoveryService).requeueReadyJob(
                eq(12L),
                any(LocalDateTime.class)
        );
        verify(leaseRecoveryService).requeueStaleIdleJob(
                eq(13L),
                any(LocalDateTime.class),
                any(LocalDateTime.class)
        );
        verify(jobMapper).recoverStaleRunning(
                any(LocalDateTime.class),
                any(LocalDateTime.class)
        );
    }
}
