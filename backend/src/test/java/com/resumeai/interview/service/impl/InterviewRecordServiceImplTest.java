package com.resumeai.interview.service.impl;

import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.interview.dto.CreateInterviewRecordRequest;
import com.resumeai.resume.service.ResumeService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InterviewRecordServiceImplTest {

    @Test
    void shouldRejectResumeOwnedByAnotherUser() {
        ResumeService resumeService = mock(ResumeService.class);
        when(resumeService.findById(42L, "alice")).thenReturn(Optional.empty());
        InterviewRecordServiceImpl service = new InterviewRecordServiceImpl(resumeService);
        CreateInterviewRecordRequest request = new CreateInterviewRecordRequest(
                42L,
                "请介绍项目",
                "这是项目回答",
                null,
                null
        );

        assertThatThrownBy(() -> service.create(request, "alice"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND)
                );
        verify(resumeService).findById(42L, "alice");
    }
}
