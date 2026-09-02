package com.resumeai.modeleval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.resumeai.modelgateway.deepseek.DeepSeekClient;
import com.resumeai.analysis.service.impl.AiCareerServiceImpl;
import com.resumeai.modelgateway.DefaultModelGateway;
import com.resumeai.modelgateway.ModelGatewayProperties;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A6 固定评测命令行入口。
 *
 * <p>该入口供脚本在没有启动 Spring Boot Web 服务的情况下生成评测报告。
 * 当 provider=deepseek 且没有 API Key 时默认失败，避免把 LOCAL_DEMO 包装成真实模型对比。</p>
 */
public final class ModelEvaluationCli {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private ModelEvaluationCli() {
    }

    public static void main(String[] args) throws Exception {
        CliOptions options = CliOptions.parse(args);
        if ("deepseek".equals(options.provider()) && isBlank(options.apiKey())) {
            writeBlockedReport(options, "DEEPSEEK_API_KEY_EMPTY");
            if (options.allowMissingKey()) {
                return;
            }
            throw new IllegalStateException("DEEPSEEK_API_KEY is empty; cannot run real provider evaluation.");
        }
        ModelEvaluationDataset dataset = adaptDataset(loadDataset(options.datasetPath()), options);
        ModelGatewayProperties properties = new ModelGatewayProperties();
        properties.setProvider(options.provider());
        properties.setModelName(options.modelName());
        properties.setMaxPromptChars(options.maxPromptChars());
        properties.setInputTokenPriceMicrosPer1k(options.inputTokenPriceMicrosPer1k());
        properties.setOutputTokenPriceMicrosPer1k(options.outputTokenPriceMicrosPer1k());
        properties.setCostCurrency(options.costCurrency());

        DeepSeekClient deepSeekClient = new DeepSeekClient(
                options.baseUrl(),
                options.apiKey() == null ? "" : options.apiKey(),
                options.modelName(),
                options.timeoutSeconds()
        );
        DefaultModelGateway gateway = new DefaultModelGateway(deepSeekClient, properties, Clock.systemUTC());
        AiCareerServiceImpl aiCareerService = new AiCareerServiceImpl(gateway, OBJECT_MAPPER);
        ModelEvaluationReport report = new ModelEvaluationRunner(aiCareerService, Clock.systemUTC()).run(dataset);
        writeJson(options.outputPath(), Map.of(
                "blocked", false,
                "provider", options.provider(),
                "modelName", options.modelName(),
                "report", report
        ));
        if (!report.passed() && options.failOnEvaluationFailure()) {
            throw new IllegalStateException("Model evaluation failed: passedCases="
                    + report.passedCases() + "/" + report.totalCases());
        }
    }

    private static ModelEvaluationDataset loadDataset(Path path) throws IOException {
        if (path != null) {
            return OBJECT_MAPPER.readValue(path.toFile(), ModelEvaluationDataset.class);
        }
        try (InputStream input = ModelEvaluationCli.class.getResourceAsStream(
                "/model-evaluation/a6-fixed-evaluation-v1.json")) {
            if (input == null) {
                throw new IllegalStateException("Default model evaluation dataset is missing.");
            }
            return OBJECT_MAPPER.readValue(input, ModelEvaluationDataset.class);
        }
    }

    private static ModelEvaluationDataset adaptDataset(ModelEvaluationDataset dataset, CliOptions options) {
        String expectedSource = options.expectedSource();
        if (isBlank(expectedSource)) {
            expectedSource = sourceForProvider(options.provider());
        }
        String finalExpectedSource = expectedSource;
        return new ModelEvaluationDataset(
                dataset.datasetVersion(),
                options.provider(),
                options.modelName(),
                dataset.cases().stream()
                        .map(testCase -> new ModelEvaluationCase(
                                testCase.id(),
                                testCase.type(),
                                testCase.resumeText(),
                                testCase.jobDescription(),
                                testCase.question(),
                                testCase.answer(),
                                testCase.expectedSkills(),
                                testCase.expectedMissingSkills(),
                                testCase.expectedKeywords(),
                                testCase.minScore(),
                                finalExpectedSource
                        ))
                        .toList()
        );
    }

    private static String sourceForProvider(String provider) {
        if ("deepseek".equals(provider)) {
            return "DEEPSEEK";
        }
        return "LOCAL_DEMO";
    }

    private static void writeBlockedReport(CliOptions options, String reason) throws IOException {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("blocked", true);
        report.put("reason", reason);
        report.put("provider", options.provider());
        report.put("modelName", options.modelName());
        report.put("message", "Real provider evaluation requires a non-empty API key.");
        writeJson(options.outputPath(), report);
    }

    private static void writeJson(Path outputPath, Object value) throws IOException {
        Files.createDirectories(outputPath.toAbsolutePath().getParent());
        OBJECT_MAPPER.writerWithDefaultPrettyPrinter().writeValue(outputPath.toFile(), value);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    record CliOptions(
            String provider,
            String modelName,
            String apiKey,
            String baseUrl,
            int timeoutSeconds,
            int maxPromptChars,
            long inputTokenPriceMicrosPer1k,
            long outputTokenPriceMicrosPer1k,
            String costCurrency,
            Path datasetPath,
            Path outputPath,
            boolean allowMissingKey,
            boolean failOnEvaluationFailure,
            String expectedSource
    ) {
        static CliOptions parse(String[] args) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String arg : args) {
                if (!arg.startsWith("--")) {
                    throw new IllegalArgumentException("Unknown argument: " + arg);
                }
                int separator = arg.indexOf('=');
                if (separator < 0) {
                    values.put(arg.substring(2), "true");
                } else {
                    values.put(arg.substring(2, separator), arg.substring(separator + 1));
                }
            }
            return new CliOptions(
                    value(values, "provider", "local-demo").toLowerCase(Locale.ROOT),
                    value(values, "model-name", "local-deterministic-baseline"),
                    value(values, "api-key", System.getenv().getOrDefault("DEEPSEEK_API_KEY", "")),
                    value(values, "base-url", "https://api.deepseek.com"),
                    intValue(values, "timeout-seconds", 30),
                    intValue(values, "max-prompt-chars", 8_000),
                    longValue(values, "input-price-micros-per-1k", 0),
                    longValue(values, "output-price-micros-per-1k", 0),
                    value(values, "cost-currency", "USD"),
                    pathValue(values, "dataset"),
                    Path.of(value(values, "output", ".verification/a6-model-evaluation-report.json")),
                    Boolean.parseBoolean(value(values, "allow-missing-key", "false")),
                    Boolean.parseBoolean(value(values, "fail-on-evaluation-failure", "true")),
                    value(values, "expected-source", "")
            );
        }

        private static String value(Map<String, String> values, String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }

        private static int intValue(Map<String, String> values, String key, int fallback) {
            return Integer.parseInt(value(values, key, Integer.toString(fallback)));
        }

        private static long longValue(Map<String, String> values, String key, long fallback) {
            return Long.parseLong(value(values, key, Long.toString(fallback)));
        }

        private static Path pathValue(Map<String, String> values, String key) {
            String value = values.get(key);
            return isBlank(value) ? null : Path.of(value);
        }
    }
}
