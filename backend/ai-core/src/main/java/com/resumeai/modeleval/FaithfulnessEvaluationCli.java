package com.resumeai.modeleval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.resumeai.analysis.service.impl.AiCareerServiceImpl;
import com.resumeai.guardrail.FaithfulnessChecker;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 生成内容忠实度评测：在人工标注的"原文 + 声明"样例上，对比规则化溯源与裁判模型（Ollama 上的
 * Bespoke-MiniCheck，提示格式 {@code Document: ...\nClaim: ...}，输出 Yes/No）的判断。
 *
 * <p>环境变量：{@code OLLAMA_BASE_URL}（默认 http://127.0.0.1:11434）、{@code FAITHFULNESS_JUDGE_MODEL}
 * （默认 bespoke-minicheck）、{@code FAITHFULNESS_SKIP_JUDGE=true} 时只评测规则。</p>
 */
public final class FaithfulnessEvaluationCli {
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private FaithfulnessEvaluationCli() {
    }

    /** 裁判：判断原文是否支持声明。 */
    @FunctionalInterface
    public interface Judge {
        boolean supported(String document, String claim) throws Exception;
    }

    public record CaseResult(String id, String category, boolean expectedSupported, boolean ruleSupported,
                             Boolean judgeSupported, boolean combinedSupported, long judgeMillis) {
    }

    /**
     * 以"声明不实"为正类的统计：recall 为不实声明被识别的比例，falseAlarms 为真实声明被误判为不实的数量。
     */
    public record Score(int total, int correct, double accuracy, int unsupportedCases, int caught, double unsupportedRecall,
                        int falseAlarms) {
        static Score of(List<CaseResult> results, Predicate<CaseResult> predictedSupported) {
            int correct = 0, unsupported = 0, caught = 0, falseAlarms = 0;
            for (CaseResult result : results) {
                boolean predicted = predictedSupported.test(result);
                if (predicted == result.expectedSupported()) correct++;
                if (!result.expectedSupported()) {
                    unsupported++;
                    if (!predicted) caught++;
                } else if (!predicted) {
                    falseAlarms++;
                }
            }
            return new Score(results.size(), correct, ratio(correct, results.size()), unsupported, caught,
                    ratio(caught, unsupported), falseAlarms);
        }

        private static double ratio(int numerator, int denominator) {
            return denominator == 0 ? 0 : Math.round(numerator * 10_000.0 / denominator) / 10_000.0;
        }
    }

    public record Report(String dataset, String judgeModel, Score rule, Score judge, Score combined,
                         Map<String, Map<String, Integer>> correctByCategory, List<CaseResult> results) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            throw new IllegalArgumentException("Usage: FaithfulnessEvaluationCli <dataset.json> [report.json]");
        }
        Path output = Path.of(args.length == 2 ? args[1] : "target/faithfulness/report.json");
        boolean skipJudge = "true".equalsIgnoreCase(System.getenv("FAITHFULNESS_SKIP_JUDGE"));
        String model = env("FAITHFULNESS_JUDGE_MODEL", "bespoke-minicheck");
        Judge judge = skipJudge ? null : ollamaJudge(env("OLLAMA_BASE_URL", "http://127.0.0.1:11434"), model);
        Report report = evaluate(MAPPER.readTree(Path.of(args[0]).toFile()), judge, skipJudge ? null : model);
        Files.createDirectories(output.toAbsolutePath().getParent());
        MAPPER.writeValue(output.toFile(), report);
        print(report, output);
    }

    public static Report evaluate(JsonNode root, Judge judge, String judgeModel) throws Exception {
        JsonNode documents = root.path("documents");
        List<CaseResult> results = new ArrayList<>();
        for (JsonNode item : root.path("cases")) {
            String document = documents.path(item.path("document").asText()).asText();
            String claim = item.path("claim").asText();
            boolean ruleSupported = FaithfulnessChecker.check(document, List.of(claim), AiCareerServiceImpl.KNOWN_SKILLS)
                    .supported();
            Boolean judgeSupported = null;
            long startedAt = System.nanoTime();
            if (judge != null) judgeSupported = judge.supported(document, claim);
            long judgeMillis = judge == null ? 0 : (System.nanoTime() - startedAt) / 1_000_000;
            // 组合策略：任一方判定不实即视为不实。
            boolean combined = ruleSupported && (judgeSupported == null || judgeSupported);
            results.add(new CaseResult(item.path("id").asText(), item.path("category").asText(),
                    item.path("supported").asBoolean(), ruleSupported, judgeSupported, combined, judgeMillis));
        }
        Map<String, Map<String, Integer>> byCategory = new LinkedHashMap<>();
        for (CaseResult result : results) {
            Map<String, Integer> counts = byCategory.computeIfAbsent(result.category(), key -> new LinkedHashMap<>());
            counts.merge("cases", 1, Integer::sum);
            counts.merge("rule", result.ruleSupported() == result.expectedSupported() ? 1 : 0, Integer::sum);
            if (judge != null) {
                counts.merge("judge", result.judgeSupported() == result.expectedSupported() ? 1 : 0, Integer::sum);
                counts.merge("combined", result.combinedSupported() == result.expectedSupported() ? 1 : 0, Integer::sum);
            }
        }
        return new Report(root.path("version").asText(), judgeModel,
                Score.of(results, CaseResult::ruleSupported),
                judge == null ? null : Score.of(results, CaseResult::judgeSupported),
                judge == null ? null : Score.of(results, CaseResult::combinedSupported),
                byCategory, List.copyOf(results));
    }

    static Judge ollamaJudge(String baseUrl, String model) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        return (document, claim) -> {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "prompt", "Document: " + document + "\nClaim: " + claim,
                    "stream", false,
                    "options", Map.of("temperature", 0, "num_predict", 2));
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/generate"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Judge model call failed: HTTP " + response.statusCode());
            }
            String answer = MAPPER.readTree(response.body()).path("response").asText().trim().toLowerCase(Locale.ROOT);
            return answer.startsWith("yes");
        };
    }

    private static void print(Report report, Path output) {
        System.out.printf("Faithfulness evaluation %s, %d cases%n", report.dataset(), report.results().size());
        printScore("rule", report.rule());
        if (report.judge() != null) {
            printScore("judge(" + report.judgeModel() + ")", report.judge());
            printScore("rule+judge", report.combined());
        }
        report.correctByCategory().forEach((category, counts) -> System.out.printf("  %-20s %s%n", category, counts));
        System.out.println("Report: " + output.toAbsolutePath());
    }

    private static void printScore(String name, Score score) {
        System.out.printf("  %-28s accuracy=%.1f%% caught=%d/%d falseAlarms=%d%n",
                name, score.accuracy() * 100, score.caught(), score.unsupportedCases(), score.falseAlarms());
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
