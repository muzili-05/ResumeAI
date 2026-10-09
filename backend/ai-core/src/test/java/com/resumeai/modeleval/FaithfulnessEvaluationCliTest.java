package com.resumeai.modeleval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FaithfulnessEvaluationCliTest {
    /** 与评测脚本共用同一份标注数据，规则的表现在此作为离线回归门槛。 */
    private static final Path DATASET = Path.of("../../scripts/faithfulness-eval/claims-v1.json");

    @Test
    void ruleCheckCatchesMetricAndTechnologyFabricationWithoutFalseAlarms() throws Exception {
        var report = FaithfulnessEvaluationCli.evaluate(dataset(), null, null);

        assertThat(report.judge()).isNull();
        assertThat(report.rule().falseAlarms()).isZero();
        assertThat(report.correctByCategory().get("inflated_metric")).containsEntry("rule", 3);
        assertThat(report.correctByCategory().get("nonexistent_tech")).containsEntry("rule", 3);
        // 角色夸大与虚构结果超出规则能力，留给裁判模型；u10 因"微服务"一词被规则识别。
        assertThat(report.correctByCategory().get("role_inflation")).containsEntry("rule", 0);
        assertThat(report.rule().caught()).isEqualTo(7);
    }

    @Test
    void combinedVerdictFlagsClaimWhenEitherCheckRejectsIt() throws Exception {
        Set<String> judgeRejects = Set.of("带领团队完成了订单系统的重构。");
        var report = FaithfulnessEvaluationCli.evaluate(dataset(),
                (document, claim) -> !judgeRejects.contains(claim), "fake-judge");

        assertThat(report.judge().caught()).isEqualTo(1);
        assertThat(report.combined().caught()).isEqualTo(8);
        assertThat(report.combined().falseAlarms()).isZero();
        assertThat(report.correctByCategory().get("role_inflation")).containsEntry("combined", 1);
    }

    private static JsonNode dataset() throws Exception {
        return new ObjectMapper().readTree(DATASET.toFile());
    }
}
