package com.resumeai.modeleval;

import com.resumeai.analysis.model.AiModels.InterviewEvaluation;
import com.resumeai.analysis.model.AiModels.InterviewEvaluationRequest;
import com.resumeai.analysis.model.AiModels.InterviewQuestion;
import com.resumeai.analysis.model.AiModels.InterviewQuestionRequest;
import com.resumeai.analysis.model.AiModels.ResumeOptimization;
import com.resumeai.analysis.model.AiModels.ResumeProfile;
import com.resumeai.analysis.service.AiCareerService;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A6 固定评测执行器。
 *
 * <p>当前执行器只做确定性结构检查，不尝试用主观文案好坏给模型打分。
 * 后续接入真实模型对比时，可以在这里扩展 Token、成本和人工标注维度。</p>
 */
public class ModelEvaluationRunner {
    private final AiCareerService aiCareerService;
    private final Clock clock;

    public ModelEvaluationRunner(AiCareerService aiCareerService, Clock clock) {
        this.aiCareerService = aiCareerService;
        this.clock = clock;
    }

    public ModelEvaluationReport run(ModelEvaluationDataset dataset) {
        List<ModelEvaluationResult> results = dataset.cases().stream()
                .map(this::evaluate)
                .toList();
        long passed = results.stream().filter(ModelEvaluationResult::passed).count();
        return new ModelEvaluationReport(
                dataset.datasetVersion(),
                dataset.modelProvider(),
                dataset.modelName(),
                clock.instant(),
                results.size(),
                Math.toIntExact(passed),
                results
        );
    }

    private ModelEvaluationResult evaluate(ModelEvaluationCase testCase) {
        return switch (testCase.type()) {
            case RESUME_PARSE -> evaluateResumeParse(testCase);
            case RESUME_OPTIMIZE -> evaluateResumeOptimize(testCase);
            case INTERVIEW_QUESTION -> evaluateInterviewQuestion(testCase);
            case INTERVIEW_EVALUATION -> evaluateInterviewEvaluation(testCase);
        };
    }

    private ModelEvaluationResult evaluateResumeParse(ModelEvaluationCase testCase) {
        ResumeProfile profile = aiCareerService.parseResume(testCase.resumeText());
        List<String> checks = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        checkContainsAll("skills", profile.skills(), testCase.expectedSkills(), checks, failures);
        checkSource(profile.source(), testCase.expectedSource(), checks, failures);
        return result(testCase.id(), profile.source(), checks, failures);
    }

    private ModelEvaluationResult evaluateResumeOptimize(ModelEvaluationCase testCase) {
        ResumeOptimization optimization =
                aiCareerService.optimizeResume(testCase.resumeText(), testCase.jobDescription());
        List<String> checks = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        checkContainsAll("matchedSkills", optimization.matchedSkills(), testCase.expectedSkills(), checks, failures);
        checkContainsAll(
                "missingSkills",
                optimization.missingSkills(),
                testCase.expectedMissingSkills(),
                checks,
                failures
        );
        checkMinScore(optimization.score(), testCase.minScore(), checks, failures);
        checkSource(optimization.source(), testCase.expectedSource(), checks, failures);
        return result(testCase.id(), optimization.source(), checks, failures);
    }

    private ModelEvaluationResult evaluateInterviewQuestion(ModelEvaluationCase testCase) {
        InterviewQuestion question = aiCareerService.nextQuestion(
                new InterviewQuestionRequest(testCase.resumeText(), testCase.jobDescription(), List.of()));
        List<String> checks = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        checkTextContainsAny("question", question.question(), testCase.expectedKeywords(), checks, failures);
        checkSource(question.source(), testCase.expectedSource(), checks, failures);
        return result(testCase.id(), question.source(), checks, failures);
    }

    private ModelEvaluationResult evaluateInterviewEvaluation(ModelEvaluationCase testCase) {
        InterviewEvaluation evaluation = aiCareerService.evaluateAnswer(new InterviewEvaluationRequest(
                testCase.resumeText(),
                testCase.jobDescription(),
                testCase.question(),
                testCase.answer(),
                List.of()
        ));
        List<String> checks = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        checkMinScore(evaluation.score(), testCase.minScore(), checks, failures);
        checkTextContainsAny("feedback", evaluation.feedback(), testCase.expectedKeywords(), checks, failures);
        checkSource(evaluation.source(), testCase.expectedSource(), checks, failures);
        return result(testCase.id(), evaluation.source(), checks, failures);
    }

    private void checkContainsAll(
            String field,
            List<String> actual,
            List<String> expected,
            List<String> checks,
            List<String> failures
    ) {
        if (expected == null || expected.isEmpty()) {
            return;
        }
        List<String> normalizedActual = normalizeList(actual);
        List<String> missing = expected.stream()
                .filter(value -> !normalizedActual.contains(normalize(value)))
                .toList();
        checks.add(field + " contains " + expected);
        if (!missing.isEmpty()) {
            failures.add(field + " missing " + missing + ", actual=" + actual);
        }
    }

    private void checkTextContainsAny(
            String field,
            String actual,
            List<String> expectedKeywords,
            List<String> checks,
            List<String> failures
    ) {
        if (expectedKeywords == null || expectedKeywords.isEmpty()) {
            return;
        }
        String normalizedActual = normalize(actual);
        boolean matched = expectedKeywords.stream().anyMatch(keyword -> normalizedActual.contains(normalize(keyword)));
        checks.add(field + " contains any " + expectedKeywords);
        if (!matched) {
            failures.add(field + " does not contain any expected keyword, actual=" + actual);
        }
    }

    private void checkMinScore(int actual, int minScore, List<String> checks, List<String> failures) {
        if (minScore <= 0) {
            return;
        }
        checks.add("score >= " + minScore);
        if (actual < minScore) {
            failures.add("score " + actual + " < " + minScore);
        }
    }

    private void checkSource(String actual, String expected, List<String> checks, List<String> failures) {
        if (expected == null || expected.isBlank()) {
            return;
        }
        checks.add("source == " + expected);
        if (!expected.equals(actual)) {
            failures.add("source expected " + expected + " but was " + actual);
        }
    }

    private ModelEvaluationResult result(
            String caseId,
            String actualSource,
            List<String> checks,
            List<String> failures
    ) {
        return new ModelEvaluationResult(caseId, failures.isEmpty(), actualSource, List.copyOf(checks), List.copyOf(failures));
    }

    private List<String> normalizeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().map(this::normalize).toList();
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
