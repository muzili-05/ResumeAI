package com.resumeai.outbox.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.messaging.AgentJobReadyMessage;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.model.OutboxEventType;
import com.resumeai.resume.cache.ResumeCacheService;
import com.resumeai.resume.mapper.ResumeMapper;
import com.resumeai.resume.entity.ResumeEntity;
import com.resumeai.resume.model.ResumeStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxTerminalFailureHandlerTest {
    private ResumeMapper resumeMapper;
    private ResumeCacheService cacheService;
    private AgentRunMapper runMapper;
    private AiJobMapper aiJobMapper;
    private ObjectMapper objectMapper;
    private OutboxTerminalFailureHandler handler;

    @BeforeEach
    void setUp() {
        resumeMapper = mock(ResumeMapper.class);
        cacheService = mock(ResumeCacheService.class);
        runMapper = mock(AgentRunMapper.class);
        aiJobMapper = mock(AiJobMapper.class);
        objectMapper = new ObjectMapper();
        handler = new OutboxTerminalFailureHandler(
                resumeMapper,
                cacheService,
                runMapper,
                aiJobMapper,
                objectMapper
        );
    }

    @Test
    void shouldConvergePendingJobAndMatchingRunAfterTerminalFailure()
            throws Exception {
        AgentJobReadyMessage message =
                AgentJobReadyMessage.create(88L, 301L, 4);
        AgentRunEntity run = run(4);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run);
        when(aiJobMapper.failPendingDispatch(eq(88L), any())).thenReturn(1);
        when(runMapper.markActiveFailed(
                eq(301L),
                eq("AGENT_DISPATCH_PUBLISH_FAILED"),
                any(),
                any()
        )).thenReturn(1);

        handler.handle(event(message));

        InOrder order = inOrder(runMapper, aiJobMapper);
        order.verify(runMapper).findByIdForUpdate(301L);
        order.verify(aiJobMapper).failPendingDispatch(eq(88L), any());
        order.verify(runMapper).markActiveFailed(
                eq(301L),
                eq("AGENT_DISPATCH_PUBLISH_FAILED"),
                any(),
                any()
        );
    }

    @Test
    void shouldIgnoreStaleGenerationWithoutDamagingNewerRun() throws Exception {
        AgentJobReadyMessage stale =
                AgentJobReadyMessage.create(88L, 301L, 4);
        when(runMapper.findByIdForUpdate(301L)).thenReturn(run(5));

        handler.handle(event(stale));

        verify(aiJobMapper, never()).failPendingDispatch(any(), any());
        verify(runMapper, never()).markActiveFailed(
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void shouldQuarantineInvalidPayloadWithoutDomainWrites() {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setEventId("broken");
        event.setAggregateType("AGENT_RUN");
        event.setAggregateId(301L);
        event.setEventType(OutboxEventType.AGENT_JOB_READY.name());
        event.setPayloadJson("{not-json");

        handler.handle(event);

        verify(runMapper, never()).findByIdForUpdate(any());
        verify(aiJobMapper, never()).failPendingDispatch(any(), any());
    }

    @Test
    void shouldConditionallyFailResumeWithoutOverwritingCompletedParsing() {
        ResumeEntity resume = new ResumeEntity();
        resume.setId(42L);
        resume.setOwnerUsername("alice");
        resume.setStatus(ResumeStatus.PROCESSING.name());
        when(resumeMapper.selectById(42L)).thenReturn(resume);
        when(resumeMapper.markProcessingFailed(eq(42L), any(), any())).thenReturn(0);

        OutboxEventEntity event = new OutboxEventEntity();
        event.setEventId("resume-event");
        event.setAggregateId(42L);
        event.setEventType(OutboxEventType.RESUME_PARSE_REQUESTED.name());

        handler.handle(event);

        verify(resumeMapper).markProcessingFailed(eq(42L), any(), any());
        verify(cacheService, never()).evictDetail(any(), any());
    }

    private AgentRunEntity run(int version) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(301L);
        run.setAiJobId(88L);
        run.setDispatchVersion(version);
        run.setVersion(version);
        run.setStatus(AgentRunStatus.CREATED.name());
        return run;
    }

    private OutboxEventEntity event(
            AgentJobReadyMessage message
    ) throws Exception {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setEventId(message.eventId());
        event.setAggregateType("AGENT_RUN");
        event.setAggregateId(message.runId());
        event.setEventType(OutboxEventType.AGENT_JOB_READY.name());
        event.setPayloadJson(objectMapper.writeValueAsString(message));
        return event;
    }
}
