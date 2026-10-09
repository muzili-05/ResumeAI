package com.resumeai.aiinternal;

import com.resumeai.common.logging.RequestIdContext;
import org.slf4j.MDC;
import com.resumeai.aicontract.AiContract;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aiclient.AiRuntimeProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class InternalRequestFilterTest {
    private static final String TOKEN = "01234567890123456789012345678901";
    private InternalRequestFilter filter;

    @BeforeEach
    void setUp() {
        var properties = new AiRuntimeProperties();
        properties.setInternalToken(TOKEN);
        filter = new InternalRequestFilter(properties, new ObjectMapper());
    }

    @Test
    void rejectsInvalidTokenBeforeController() throws Exception {
        var request = request();
        request.addHeader(AiContract.TOKEN_HEADER, "wrong");
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("UNAUTHORIZED");
        verifyNoInteractions(chain);
    }

    @Test
    void rejectsExpiredDeadline() throws Exception {
        var request = request();
        request.addHeader(AiContract.TOKEN_HEADER, TOKEN);
        request.addHeader(AiContract.REQUEST_ID_HEADER, "request-1");
        request.addHeader(AiContract.DEADLINE_HEADER, Long.toString(System.currentTimeMillis() - 1));
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(408);
        verifyNoInteractions(chain);
    }

    @Test
    void acceptsAuthenticatedRequestWithinDeadline() throws Exception {
        var request = request();
        request.addHeader(AiContract.TOKEN_HEADER, TOKEN);
        request.addHeader(AiContract.REQUEST_ID_HEADER, "request-1");
        request.addHeader(AiContract.DEADLINE_HEADER, Long.toString(System.currentTimeMillis() + 10_000));
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(response.getHeader(AiContract.REQUEST_ID_HEADER)).isEqualTo("request-1");
    }

    @Test
    void exposesRequestIdToLogContextOnlyDuringRequest() throws Exception {
        var request = request();
        request.addHeader(AiContract.TOKEN_HEADER, TOKEN);
        request.addHeader(AiContract.REQUEST_ID_HEADER, "req-from-api");
        request.addHeader(AiContract.DEADLINE_HEADER, Long.toString(System.currentTimeMillis() + 10_000));
        var seen = new java.util.concurrent.atomic.AtomicReference<String>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(MDC.get(RequestIdContext.MDC_KEY)));

        assertThat(seen.get()).isEqualTo("req-from-api");
        assertThat(MDC.get(RequestIdContext.MDC_KEY)).isNull();
    }

    @Test
    void rejectsRequestIdThatCouldForgeLogLines() throws Exception {
        var request = request();
        request.addHeader(AiContract.TOKEN_HEADER, TOKEN);
        request.addHeader(AiContract.REQUEST_ID_HEADER, "bad id\nforged=1");
        request.addHeader(AiContract.DEADLINE_HEADER, Long.toString(System.currentTimeMillis() + 10_000));
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        verify(chain, never()).doFilter(request, response);
    }

    private MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", "/internal/v1/resume/parse");
    }
}
