package com.resumeai.agent.tool;

/** A2 三个固定工具的稳定名称、版本和 Schema 标识。 */
public final class AgentToolContracts {
    public static final String VERSION = "1.0.0";

    public static final AgentToolContract JD_ANALYZER = new AgentToolContract(
            "jd-analyzer",
            VERSION,
            "career-agent.jd-analysis-input",
            "career-agent.jd-profile",
            VERSION,
            "agent/schemas/jd-analysis-input-v1.schema.json",
            "agent/schemas/jd-profile-v1.schema.json"
    );

    public static final AgentToolContract RESUME_EVIDENCE_EXTRACTOR =
            new AgentToolContract(
                    "resume-evidence-extractor",
                    VERSION,
                    "career-agent.resume-evidence-input",
                    "career-agent.resume-evidence-set",
                    VERSION,
                    "agent/schemas/resume-evidence-input-v1.schema.json",
                    "agent/schemas/resume-evidence-set-v1.schema.json"
            );

    public static final AgentToolContract GAP_ANALYZER = new AgentToolContract(
            "gap-analyzer",
            VERSION,
            "career-agent.gap-analysis-input",
            "career-agent.gap-report",
            VERSION,
            "agent/schemas/gap-analysis-input-v1.schema.json",
            "agent/schemas/gap-report-v1.schema.json"
    );

    public static final AgentToolContract RESUME_DRAFT_GENERATOR =
            new AgentToolContract(
                    "resume-draft-generator",
                    VERSION,
                    "career-agent.rewrite-draft-input",
                    "career-agent.rewrite-draft",
                    VERSION,
                    "agent/schemas/resume-draft-input-v1.schema.json",
                    "agent/schemas/resume-draft-v1.schema.json"
            );

    public static final AgentToolContract STRUCTURE_FACT_CHECKER =
            new AgentToolContract(
                    "structure-fact-checker",
                    VERSION,
                    "career-agent.fact-check-input",
                    "career-agent.fact-check-report",
                    VERSION,
                    "agent/schemas/structure-fact-check-input-v1.schema.json",
                    "agent/schemas/structure-fact-check-report-v1.schema.json"
            );

    public static final AgentToolContract REPORT_ASSEMBLER =
            new AgentToolContract(
                    "report-assembler",
                    VERSION,
                    "career-agent.report-assembly-input",
                    "career-agent.final-report",
                    VERSION,
                    "agent/schemas/report-assembly-input-v1.schema.json",
                    "agent/schemas/resume-optimization-report-v1.schema.json"
            );

    /**
     * A4 事实门禁使用独立名称与 2.0.0 Schema。
     *
     * <p>不能原地修改 A3 的 1.0.0 契约，否则历史 Run 恢复时会用新代码解释旧
     * Artifact，破坏可回放性。</p>
     */
    public static final AgentToolContract EVIDENCE_FACT_CHECKER =
            new AgentToolContract(
                    "evidence-fact-checker",
                    "2.0.0",
                    "career-agent.evidence-fact-check-input",
                    "career-agent.evidence-fact-check-report",
                    "2.0.0",
                    "agent/schemas/evidence-fact-check-input-v2.schema.json",
                    "agent/schemas/evidence-fact-check-report-v2.schema.json"
            );

    public static final AgentToolContract FACT_GATED_REPORT_ASSEMBLER =
            new AgentToolContract(
                    "fact-gated-report-assembler",
                    "2.0.0",
                    "career-agent.fact-gated-report-input",
                    "career-agent.fact-gated-final-report",
                    "2.0.0",
                    "agent/schemas/fact-gated-report-input-v2.schema.json",
                    "agent/schemas/fact-gated-final-report-v2.schema.json"
            );

    private AgentToolContracts() {
    }
}
