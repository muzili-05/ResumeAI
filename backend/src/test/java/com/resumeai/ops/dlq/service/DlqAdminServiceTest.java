package com.resumeai.ops.dlq.service;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.GetResponse;
import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.observability.ResumeAiMetrics;
import com.resumeai.ops.dlq.config.DlqAdminProperties;
import com.resumeai.ops.dlq.mapper.DlqOperationAuditMapper;
import com.resumeai.resume.config.ResumeRabbitProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.resumeai.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.core.ChannelCallback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DlqAdminServiceTest {
    private RabbitAdmin rabbitAdmin;
    private RabbitTemplate rabbitTemplate;
    private Channel channel;
    private DlqOperationAuditMapper auditMapper;
    private DlqAdminService service;

    @BeforeEach
    void setUp() {
        rabbitAdmin = mock(RabbitAdmin.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        channel = mock(Channel.class);
        auditMapper = mock(DlqOperationAuditMapper.class);
        AgentDispatchProperties agent = new AgentDispatchProperties();
        ResumeRabbitProperties resume = new ResumeRabbitProperties();
        DlqAdminProperties admin = new DlqAdminProperties();
        admin.setMaxBatch(5);
        admin.setPeekLimit(5);
        service = new DlqAdminService(
                rabbitAdmin,
                rabbitTemplate,
                agent,
                resume,
                admin,
                auditMapper,
                new ResumeAiMetrics(new SimpleMeterRegistry())
        );
    }

    @Test
    void rejectsUnknownQueueBeforeTouchingRabbit() {
        assertThatThrownBy(() -> service.peek("unknown", 1))
                .hasMessageContaining("不允许操作");
    }

    @Test
    void peeksWithoutRemovingMessageBody() throws Exception {
        GetResponse response = response("event-1", "payload".getBytes());
        when(channel.basicGet("career.agent.dead.queue", false))
                .thenReturn(response)
                .thenReturn(null);
        doAnswer(invocation -> invocation.<ChannelCallback<?>>getArgument(0).doInRabbit(channel))
                .when(rabbitTemplate).execute(any(ChannelCallback.class));

        var result = service.peek("career.agent.dead.queue", 10);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).messageId()).isEqualTo("event-1");
        assertThat(result.get(0).payloadSha256()).hasSize(64);
        verify(channel).basicNack(7L, false, true);
    }

    @Test
    void replaysOnlyAfterBrokerConfirmAndAcknowledgesSource() throws Exception {
        GetResponse response = response("event-2", "payload".getBytes());
        when(channel.basicGet("career.agent.dead.queue", false))
                .thenReturn(response)
                .thenReturn(null);
        when(channel.waitForConfirms(3_000L)).thenReturn(true);
        doAnswer(invocation -> invocation.<ChannelCallback<?>>getArgument(0).doInRabbit(channel))
                .when(rabbitTemplate).execute(any(ChannelCallback.class));

        var result = service.replay("career.agent.dead.queue", 10, "ops", "manual retry");

        assertThat(result.processed()).isEqualTo(1);
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        verify(channel).basicPublish(
                org.mockito.ArgumentMatchers.eq("career.agent.exchange"),
                org.mockito.ArgumentMatchers.eq("agent.run.ready"),
                any(AMQP.BasicProperties.class),
                any(byte[].class)
        );
        verify(channel).basicAck(7L, false);
        verify(auditMapper).insertAudit(any());
    }

    @Test
    void requeuesSourceMessageWhenReplayDoesNotReceiveBrokerConfirm() throws Exception {
        GetResponse response = response("event-3", "payload".getBytes());
        when(channel.basicGet("career.agent.dead.queue", false)).thenReturn(response);
        when(channel.waitForConfirms(3_000L)).thenReturn(false);
        doAnswer(invocation -> invocation.<ChannelCallback<?>>getArgument(0).doInRabbit(channel))
                .when(rabbitTemplate).execute(any(ChannelCallback.class));

        assertThatThrownBy(() -> service.replay("career.agent.dead.queue", 1, "ops", "retry"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DLQ 操作未完成");

        verify(channel).basicNack(7L, false, true);
        verify(auditMapper).insertAudit(any());
    }

    private GetResponse response(String messageId, byte[] body) {
        AMQP.BasicProperties properties = new AMQP.BasicProperties.Builder()
                .messageId(messageId)
                .contentType("application/json")
                .build();
        return new GetResponse(new Envelope(7L, false, "career.agent.dlx", "agent.dead"), properties, body, 0);
    }
}
