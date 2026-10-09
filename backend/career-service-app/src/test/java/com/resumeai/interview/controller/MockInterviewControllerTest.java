package com.resumeai.interview.controller;

import com.resumeai.interview.service.MockInterviewService;
import com.resumeai.observability.ResumeAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class MockInterviewControllerTest {
    private static final String ANSWER = "{\"answer\":\"我负责订单服务的缓存一致性改造和压测验证\"}";
    private final MockInterviewService service = mock(MockInterviewService.class);

    @Test
    void answersBusyWhenEvaluationPoolIsFull() throws Exception {
        var registry = new SimpleMeterRegistry();
        Executor full = command -> { throw new RejectedExecutionException("pool full"); };

        String body = stream(controller(full, registry));

        assertThat(body).contains("event:error").contains("data:busy");
        verify(service, never()).answer(anyLong(), anyString(), anyString());
        assertThat(registry.find("resumeai.sse.requests").tag("status", "rejected").counter().count()).isEqualTo(1.0);
    }

    @Test
    void evaluatesAnswerOnDedicatedExecutor() throws Exception {
        String body = stream(controller(Runnable::run, new SimpleMeterRegistry()));

        assertThat(body).contains("event:status").contains("event:result");
        verify(service).answer(7L, "我负责订单服务的缓存一致性改造和压测验证", "alice");
    }

    private MockInterviewController controller(Executor executor, SimpleMeterRegistry registry) {
        return new MockInterviewController(service, new ResumeAiMetrics(registry), executor);
    }

    private String stream(MockInterviewController controller) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        MvcResult result = mvc.perform(post("/api/interviews/sessions/7/answers/stream")
                        .principal(new UsernamePasswordAuthenticationToken("alice", null))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ANSWER))
                .andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result.getAsyncResult(5_000);
            mvc.perform(asyncDispatch(result));
        }
        return result.getResponse().getContentAsString();
    }
}
