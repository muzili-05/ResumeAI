package com.resumeai.modeleval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.resumeai.aicontract.AiModels.EvidenceReference;
import com.resumeai.aicontract.AiModels.RequirementAnalysis;
import com.resumeai.aicontract.AiModels.RequirementCriterion;
import com.resumeai.aicontract.AiModels.ResumeOptimization;
import com.resumeai.analysis.service.AiCareerService;
import com.resumeai.analysis.service.impl.AiCareerServiceImpl;
import com.resumeai.guardrail.FaithfulnessChecker;
import com.resumeai.modelgateway.ModelGatewayResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 简历与 JD 逐条匹配的准确度评测：按人工标注的检查点统计覆盖率、判断准确率、证据召回和降级率。
 */
public final class AnalysisAccuracyEvaluationCli {
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Set<String> EVIDENCE_STATUSES = Set.of("MATCHED", "PARTIAL");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern BLANK = Pattern.compile("[\\s\\u3000]+");

    /** 工具类不实例化。 */
    private AnalysisAccuracyEvaluationCli() {
    }

    public record Dataset(String version, String description, List<EvalCase> cases) {
    }

    public record EvalCase(String id, List<String> probes, String description, List<String> resumeLines,
                           List<String> jobDescriptionLines, List<Checkpoint> checkpoints) {
    }

    /**
     * evidence 为别名之外也可接受的关键原文；acceptPartial 用于“提到了但没用过”的反例，模型判 PARTIAL 不算错，
     * 判 MATCHED 才算错。
     */
    public record Checkpoint(String id, String requirement, List<String> aliases, boolean hasEvidence,
                             List<String> evidence, boolean acceptPartial) {
    }

    /** predicted 和 correct 为空表示模型拆出的要求里找不到这个检查点。 */
    public record CheckpointResult(String id, boolean expected, boolean found, Boolean predicted, Boolean correct,
                                   Boolean evidenceFound, List<String> matchedTexts) {
    }

    /**
     * labeledMatchRate 为标注有证据的检查点占比，用来和服务返回的 score 对照；unsupportedTerms 是改写文案 claims 里简历原文找不到的技术词；
     * requirements 按“优先级|状态|要求原文”记录模型拆出的每条要求，用来对比多轮之间分数为什么不同；
     * rawCriteria 和 droppedEvidence 取自模型原始 JSON，用来区分子要求状态是模型自己判的，还是证据被服务端丢掉后降级的。
     */
    public record CaseRun(String caseId, List<String> probes, int round, String source, int score,
                          int labeledMatchRate, long millis, List<CheckpointResult> checkpoints,
                          List<String> claims, List<String> unsupportedTerms, List<String> requirements,
                          List<String> rawCriteria, List<String> droppedEvidence) {
    }

    public record Metrics(int runs, int fallbackRuns, double fallbackRate, int checkpoints, int found,
                          double coverage, int correct, double accuracy, int falseNegatives, int falsePositives,
                          int evidenceExpected, int evidenceFound, double evidenceRecall, double scoreGap,
                          int claimAlertRuns) {
    }

    public record Report(String dataset, String provider, String modelName, int maxPromptChars, int repeat,
                         String generatedAt, Metrics overall, Map<String, Metrics> byProbe, List<CaseRun> runs) {
    }

    /** 模型输出里与检查点对上的一条要求或子要求。 */
    private record Hit(String text, String status, List<String> evidenceIds) {
    }

    /** 读取数据集，逐条调用简历优化分析，写出报告并在控制台打印汇总。 */
    public static void main(String[] args) throws Exception {
        ModelEvaluationCli.CliOptions options = ModelEvaluationCli.CliOptions.parse(args);
        int repeat = repeatOption(args);
        validate(options);
        Dataset dataset = MAPPER.readValue(options.datasetPath().toFile(), Dataset.class);
        AtomicReference<String> rawContent = new AtomicReference<>("");
        AiCareerService service = ModelEvaluationCli.careerService(options, gateway -> request -> {
            Optional<ModelGatewayResult> result = gateway.chatJson(request);
            rawContent.set(result.map(ModelGatewayResult::content).orElse(""));
            return result;
        });
        List<CaseRun> runs = evaluate(service, rawContent::get, dataset, repeat);
        Report report = new Report(dataset.version(), options.provider(), options.modelName(), options.maxPromptChars(),
                repeat, Instant.now().toString(), metricsOf(runs), byProbe(runs), runs);
        Files.createDirectories(options.outputPath().toAbsolutePath().getParent());
        MAPPER.writeValue(options.outputPath().toFile(), report);
        print(report, options.outputPath());
    }

    /** 每条用例调用 repeat 次，模型输出有随机性，多跑几次才能看出波动；rawContent 返回最近一次模型调用的原始 JSON。 */
    public static List<CaseRun> evaluate(AiCareerService service, Supplier<String> rawContent, Dataset dataset, int repeat) {
        List<CaseRun> runs = new ArrayList<>();
        for (int round = 1; round <= repeat; round++) {
            for (EvalCase evalCase : dataset.cases()) {
                runs.add(run(service, rawContent, evalCase, round));
            }
        }
        return runs;
    }

    /** 命令行入口只接受带数据集和输出路径的调用，deepseek 必须有 Key，避免把本地规则结果当成模型基线。 */
    private static void validate(ModelEvaluationCli.CliOptions options) {
        if (options.datasetPath() == null) {
            throw new IllegalArgumentException("Usage: AnalysisAccuracyEvaluationCli --dataset=<json> --output=<json> "
                    + "[--provider=deepseek|agy|local-demo] [--model-name=...] [--max-prompt-chars=16000] [--repeat=1]");
        }
        if ("deepseek".equals(options.provider()) && (options.apiKey() == null || options.apiKey().isBlank())) {
            throw new IllegalStateException("DEEPSEEK_API_KEY is empty; cannot run real provider evaluation.");
        }
    }

    /** 读取 --repeat，公共参数解析不认识这个键。 */
    private static int repeatOption(String[] args) {
        return Arrays.stream(args)
                .filter(arg -> arg.startsWith("--repeat="))
                .map(arg -> Integer.parseInt(arg.substring("--repeat=".length())))
                .findFirst()
                .orElse(1);
    }

    /** 调用一次分析并逐个检查点判分。 */
    private static CaseRun run(AiCareerService service, Supplier<String> rawContent, EvalCase evalCase, int round) {
        String resume = String.join("\n", evalCase.resumeLines());
        String jobDescription = String.join("\n", evalCase.jobDescriptionLines());
        long startedAt = System.nanoTime();
        ResumeOptimization result = service.optimizeResume(resume, jobDescription);
        long millis = (System.nanoTime() - startedAt) / 1_000_000;
        Map<String, EvidenceReference> evidenceById = safe(result.evidence()).stream()
                .collect(Collectors.toMap(EvidenceReference::evidenceId, Function.identity(), (first, ignored) -> first));
        List<CheckpointResult> checkpoints = evalCase.checkpoints().stream()
                .map(checkpoint -> judge(checkpoint, safe(result.requirementAnalyses()), evidenceById))
                .toList();
        long labeled = evalCase.checkpoints().stream().filter(Checkpoint::hasEvidence).count();
        int labeledMatchRate = Math.round(labeled * 100F / evalCase.checkpoints().size());
        List<String> claims = new ArrayList<>();
        if (result.optimizedSummary() != null && !result.optimizedSummary().isBlank()) claims.add(result.optimizedSummary());
        claims.addAll(safe(result.rewrittenHighlights()));
        List<String> unsupportedTerms = FaithfulnessChecker.check(resume, claims, AiCareerServiceImpl.KNOWN_SKILLS)
                .findings().stream().flatMap(finding -> finding.unsupportedTerms().stream()).distinct().toList();
        JsonNode raw = readTree(rawContent.get());
        return new CaseRun(evalCase.id(), evalCase.probes(), round, result.source(), result.score(),
                labeledMatchRate, millis, checkpoints, List.copyOf(claims), unsupportedTerms,
                safe(result.requirementAnalyses()).stream()
                        .map(item -> item.priority() + "|" + item.status() + "|" + item.requirementText()).toList(),
                rawCriteria(raw, evidenceById.keySet()), droppedEvidence(raw, evidenceById.keySet()));
    }

    /** 解析模型原始返回；没有调用模型或不是合法 JSON 时返回空节点。 */
    private static JsonNode readTree(String content) {
        try {
            return MAPPER.readTree(content);
        } catch (Exception exception) {
            return MissingNode.getInstance();
        }
    }

    /**
     * 按“模型给的状态|保留的证据数/引用的证据数|要求原文 > 子要求原文”列出每条子要求。
     * 模型判 MATCHED 但引用的证据一条都没保留时，服务端会把它降成 UNKNOWN。
     */
    private static List<String> rawCriteria(JsonNode raw, Set<String> keptEvidenceIds) {
        List<String> lines = new ArrayList<>();
        for (JsonNode requirement : raw.path("requirementAnalyses")) {
            for (JsonNode criterion : requirement.path("criteria")) {
                List<String> ids = new ArrayList<>();
                criterion.path("evidenceIds").forEach(id -> ids.add(id.asText().trim()));
                long kept = ids.stream().filter(keptEvidenceIds::contains).count();
                lines.add(criterion.path("status").asText() + "|" + kept + "/" + ids.size() + "|"
                        + requirement.path("requirementText").asText() + " > " + criterion.path("criterionText").asText());
            }
        }
        return lines;
    }

    /** 模型引用了、但在简历原文里定位不到而被服务端丢掉的证据原文。 */
    private static List<String> droppedEvidence(JsonNode raw, Set<String> keptEvidenceIds) {
        List<String> dropped = new ArrayList<>();
        for (JsonNode evidence : raw.path("evidence")) {
            if (!keptEvidenceIds.contains(evidence.path("evidenceId").asText().trim())) {
                dropped.add(evidence.path("evidenceId").asText() + "|" + evidence.path("sourceText").asText());
            }
        }
        return dropped;
    }

    /**
     * 命中的条目里只要有一个是 MATCHED 或 PARTIAL，就算模型判断为有证据；挂上的证据提到任一别名或命中标注原文即算召回，
     * 技能栏也算，这个指标只用来发现证据被丢掉。
     */
    private static CheckpointResult judge(Checkpoint checkpoint, List<RequirementAnalysis> requirements,
                                          Map<String, EvidenceReference> evidenceById) {
        List<Hit> hits = findHits(checkpoint.aliases(), requirements);
        if (hits.isEmpty()) {
            return new CheckpointResult(checkpoint.id(), checkpoint.hasEvidence(), false, null, null,
                    checkpoint.hasEvidence() ? false : null, List.of());
        }
        boolean predicted = hits.stream().anyMatch(hit -> EVIDENCE_STATUSES.contains(hit.status()));
        boolean matched = hits.stream().anyMatch(hit -> "MATCHED".equals(hit.status()));
        boolean correct = predicted == checkpoint.hasEvidence() || (checkpoint.acceptPartial() && !matched);
        Boolean evidenceFound = checkpoint.hasEvidence()
                ? hits.stream()
                .flatMap(hit -> hit.evidenceIds().stream())
                .map(evidenceById::get)
                .filter(Objects::nonNull)
                .anyMatch(evidence -> containsAlias(evidence.sourceText(), checkpoint.aliases())
                        || overlaps(evidence.sourceText(), checkpoint.evidence()))
                : null;
        List<String> matchedTexts = hits.stream().map(hit -> hit.status() + " " + hit.text()).toList();
        return new CheckpointResult(checkpoint.id(), checkpoint.hasEvidence(), true, predicted, correct,
                evidenceFound, matchedTexts);
    }

    /** 优先匹配子要求；一条要求下没有子要求命中时，才用要求文本本身匹配。 */
    private static List<Hit> findHits(List<String> aliases, List<RequirementAnalysis> requirements) {
        List<Hit> hits = new ArrayList<>();
        for (RequirementAnalysis requirement : requirements) {
            List<RequirementCriterion> criteria = safe(requirement.criteria());
            List<Hit> criterionHits = criteria.stream()
                    .filter(criterion -> containsAlias(criterion.criterionText(), aliases))
                    .map(criterion -> new Hit(criterion.criterionText(), criterion.status(),
                            safe(criterion.evidenceIds())))
                    .toList();
            if (!criterionHits.isEmpty()) {
                hits.addAll(criterionHits);
            } else if (containsAlias(requirement.requirementText(), aliases)) {
                List<String> evidenceIds = criteria.stream()
                        .flatMap(criterion -> safe(criterion.evidenceIds()).stream())
                        .toList();
                hits.add(new Hit(requirement.requirementText(), requirement.status(), evidenceIds));
            }
        }
        return hits;
    }

    /** 英文别名只把字母数字当边界，中文紧挨英文时也能命中，例如“熟悉Redis”。 */
    private static boolean containsAlias(String text, List<String> aliases) {
        if (text == null) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        return aliases.stream().map(alias -> alias.toLowerCase(Locale.ROOT)).anyMatch(alias ->
                HAN.matcher(alias).find()
                        ? lower.contains(alias)
                        : Pattern.compile("(?<![a-z0-9])" + Pattern.quote(alias) + "(?![a-z0-9])").matcher(lower).find());
    }

    /** 忽略空白后，模型证据和标注原文任一方包含另一方即算重叠。 */
    private static boolean overlaps(String sourceText, List<String> expectedSnippets) {
        String source = normalize(sourceText);
        if (source.isEmpty()) return false;
        return safe(expectedSnippets).stream().map(AnalysisAccuracyEvaluationCli::normalize)
                .anyMatch(snippet -> source.contains(snippet) || snippet.contains(source));
    }

    /** 去掉全部空白并转小写。 */
    private static String normalize(String text) {
        return text == null ? "" : BLANK.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** 按 probe 分组统计，保持数据集里首次出现的顺序。 */
    private static Map<String, Metrics> byProbe(List<CaseRun> runs) {
        Map<String, List<CaseRun>> groups = new LinkedHashMap<>();
        for (CaseRun run : runs) {
            for (String probe : run.probes()) {
                groups.computeIfAbsent(probe, key -> new ArrayList<>()).add(run);
            }
        }
        Map<String, Metrics> result = new LinkedHashMap<>();
        groups.forEach((probe, group) -> result.put(probe, metricsOf(group)));
        return result;
    }

    /** 打印总体、分组和每条用例的结果。 */
    private static void print(Report report, Path output) {
        System.out.printf("数据集 %s | provider=%s model=%s maxPromptChars=%d | 每条用例跑 %d 次%n",
                report.dataset(), report.provider(), report.modelName(), report.maxPromptChars(), report.repeat());
        System.out.println("总体     " + describe(report.overall()));
        report.byProbe().forEach((probe, metrics) ->
                System.out.printf("%-14s %s%n", probe, describe(metrics)));
        for (CaseRun run : report.runs()) {
            List<String> missing = run.checkpoints().stream().filter(item -> !item.found())
                    .map(CheckpointResult::id).toList();
            List<String> wrong = run.checkpoints().stream()
                    .filter(item -> item.found() && !item.correct())
                    .map(item -> item.id() + (item.expected() ? "(漏判)" : "(误判)")).toList();
            List<String> noEvidence = run.checkpoints().stream()
                    .filter(item -> Boolean.FALSE.equals(item.evidenceFound()) && item.found())
                    .map(CheckpointResult::id).toList();
            System.out.printf("  #%d %-28s source=%-10s score=%3d 标注匹配率=%3d 耗时=%6dms 未找到=%s 判错=%s 证据未召回=%s 编造词=%s%n",
                    run.round(), run.caseId(), run.source(), run.score(), run.labeledMatchRate(), run.millis(),
                    missing, wrong, noEvidence, run.unsupportedTerms());
        }
        System.out.println("报告：" + output.toAbsolutePath());
    }

    /** 把一组指标格式化成一行。 */
    private static String describe(Metrics metrics) {
        return String.format(Locale.ROOT,
                "覆盖率 %5.1f%% (%d/%d)  判断准确率 %5.1f%% (%d/%d，漏判 %d，误判 %d)  证据召回 %5.1f%% (%d/%d)  降级 %d/%d  分数偏差 %4.1f  编造告警 %d/%d",
                metrics.coverage() * 100, metrics.found(), metrics.checkpoints(),
                metrics.accuracy() * 100, metrics.correct(), metrics.found(), metrics.falseNegatives(),
                metrics.falsePositives(), metrics.evidenceRecall() * 100, metrics.evidenceFound(),
                metrics.evidenceExpected(), metrics.fallbackRuns(), metrics.runs(), metrics.scoreGap(),
                metrics.claimAlertRuns(), metrics.runs());
    }

    /** 模型返回的列表可能为 null。 */
    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values;
    }

    /**
     * 汇总一组运行结果；判断准确率只在找到的检查点里算，证据召回的分母是全部标注有证据的检查点。
     * 分数偏差是 |score − 标注匹配率| 的平均值；标注匹配率不加权且含非技术检查点，只用于前后对比。
     */
    private static Metrics metricsOf(List<CaseRun> runs) {
        int fallback = 0, total = 0, found = 0, correct = 0, falseNegatives = 0, falsePositives = 0;
        int evidenceExpected = 0, evidenceFound = 0, scoreGapSum = 0, claimAlerts = 0;
        for (CaseRun run : runs) {
            if (!"DEEPSEEK".equals(run.source())) fallback++;
            if (!run.unsupportedTerms().isEmpty()) claimAlerts++;
            scoreGapSum += Math.abs(run.score() - run.labeledMatchRate());
            for (CheckpointResult item : run.checkpoints()) {
                total++;
                if (item.expected()) {
                    evidenceExpected++;
                    if (Boolean.TRUE.equals(item.evidenceFound())) evidenceFound++;
                }
                if (!item.found()) continue;
                found++;
                if (item.correct()) correct++;
                else if (item.expected()) falseNegatives++;
                else falsePositives++;
            }
        }
        return new Metrics(runs.size(), fallback, ratio(fallback, runs.size()), total, found, ratio(found, total),
                correct, ratio(correct, found), falseNegatives, falsePositives, evidenceExpected, evidenceFound,
                ratio(evidenceFound, evidenceExpected), runs.isEmpty() ? 0 : Math.round(scoreGapSum * 10.0 / runs.size()) / 10.0, claimAlerts);
    }

    /** 保留四位小数的比例，分母为 0 时返回 0。 */
    private static double ratio(int numerator, int denominator) {
        return denominator == 0 ? 0 : Math.round(numerator * 10_000.0 / denominator) / 10_000.0;
    }
}
