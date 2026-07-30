package com.resumeai.resume.service.impl;

import com.resumeai.resume.dto.BrowserJobImportRequest;
import com.resumeai.resume.entity.JobImportEntity;
import com.resumeai.resume.mapper.JobImportMapper;
import com.resumeai.resume.service.BrowserImportTokenService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobImportServiceImplTest {

    @Test
    void shouldSaveCurrentPageJobForTheTokenOwner() {
        JobImportMapper mapper = mock(JobImportMapper.class);
        BrowserImportTokenService tokenService = mock(BrowserImportTokenService.class);
        when(tokenService.resolveUsername("token")).thenReturn(Optional.of("alice"));
        JobImportServiceImpl service = new JobImportServiceImpl(mapper, tokenService);

        var result = service.importFromBrowser("token", new BrowserJobImportRequest(
                "Java 后端开发实习生",
                "示例科技",
                "熟悉 Java、Spring Boot、MySQL 和 Redis。",
                "https://www.zhipin.com/job_detail/example"
        ));

        assertThat(result.jobTitle()).isEqualTo("Java 后端开发实习生");
        assertThat(result.companyName()).isEqualTo("示例科技");
        assertThat(result.jobDescription()).contains("Spring Boot");
        verify(mapper).insert(any(JobImportEntity.class));
    }
}
