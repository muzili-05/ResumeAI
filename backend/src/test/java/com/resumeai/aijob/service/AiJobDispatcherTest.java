package com.resumeai.aijob.service;

import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.runtime.recovery.AgentLeaseRecoveryService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Executor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiJobDispatcherTest {

    @Test
    void shouldRecoverAndDispatchPendingJobs() {
        AiJobMapper mapper = mock(AiJobMapper.class);
        AiJobProcessor processor = mock(AiJobProcessor.class);
        AgentRunMapper runMapper = mock(AgentRunMapper.class);
        AgentCheckpointService checkpointService =
                mock(AgentCheckpointService.class);
        AgentLeaseRecoveryService leaseRecoveryService =
                mock(AgentLeaseRecoveryService.class);
        AiJobProperties properties = new AiJobProperties();
        properties.setDispatchBatchSize(2);
        Executor directExecutor = Runnable::run;
        AiJobDispatcher dispatcher = new AiJobDispatcher(
                mapper,
                processor,
                properties,
                runMapper,
                checkpointService,
                leaseRecoveryService,
                directExecutor
        );
        when(runMapper.findExpiredControlledIds(2))
                .thenReturn(List.of(301L));
        when(checkpointService.expireControlledRunFromScheduler(301L))
                .thenReturn(true);
        when(mapper.findReadyControlledRunIds(2))
                .thenReturn(List.of(302L));
        when(leaseRecoveryService.requeueReadyJob(eq(302L), any()))
                .thenReturn(true);
        when(mapper.findPendingIds(2)).thenReturn(List.of(1L, 2L));

        dispatcher.dispatchPending();

        verify(checkpointService)
                .expireControlledRunFromScheduler(301L);
        verify(leaseRecoveryService).requeueReadyJob(eq(302L), any());
        verify(mapper).recoverStaleRunning(any(), any());
        verify(processor).process(1L);
        verify(processor).process(2L);
    }

    @Test
    void shouldDispatchCommittedReadyEvent() {
        AiJobMapper mapper = mock(AiJobMapper.class);
        AiJobProcessor processor = mock(AiJobProcessor.class);
        AgentRunMapper runMapper = mock(AgentRunMapper.class);
        AgentCheckpointService checkpointService =
                mock(AgentCheckpointService.class);
        AgentLeaseRecoveryService leaseRecoveryService =
                mock(AgentLeaseRecoveryService.class);
        AiJobDispatcher dispatcher = new AiJobDispatcher(
                mapper,
                processor,
                new AiJobProperties(),
                runMapper,
                checkpointService,
                leaseRecoveryService,
                Runnable::run
        );

        dispatcher.onReady(new AiJobReadyEvent(9L));

        verify(processor).process(9L);
    }
}
