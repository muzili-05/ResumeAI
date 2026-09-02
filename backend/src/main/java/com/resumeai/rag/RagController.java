package com.resumeai.rag;

import com.resumeai.common.api.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/rag")
@Validated
public class RagController {
    private final RagService ragService;

    public RagController(RagService ragService) { this.ragService = ragService; }

    @GetMapping("/search")
    public ApiResponse<List<RagSearchResult>> search(@RequestParam @NotBlank String query,
                                                     @RequestParam(required = false) @Min(1) @Max(20) Integer topK) {
        return ApiResponse.ok(ragService.search(query, topK));
    }
}
