package com.resumeai.aiinternal;

import com.resumeai.aicontract.RagSearchRequest;
import com.resumeai.aicontract.RagSearchResult;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.rag.RagProperties;
import com.resumeai.rag.RagService;
import com.resumeai.rag.UserKnowledgeService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiInternalControllerTest {
    @Test
    void ragSearchLimitsContentWithAiSideConfiguration() {
        RagService ragService = mock(RagService.class);
        RagProperties properties = new RagProperties();
        properties.setMaxResultContentChars(5);
        when(ragService.search("Redis", 2, "alice")).thenReturn(List.of(
                new RagSearchResult("1", 0.9, "Redis 缓存击穿与雪崩", "redis.md", "缓存"),
                new RagSearchResult("2", 0.8, "短文本", "redis.md", null)));
        var controller = new AiInternalController(mock(AiCareerService.class), ragService, properties,
                mock(UserKnowledgeService.class));

        List<RagSearchResult> results = controller.search(new RagSearchRequest("Redis", 2), "alice").data();

        assertThat(results).extracting(RagSearchResult::content).containsExactly("Redis", "短文本");
        assertThat(results.get(0).section()).isEqualTo("缓存");
    }
}
