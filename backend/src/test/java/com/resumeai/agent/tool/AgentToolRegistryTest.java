package com.resumeai.agent.tool;

import com.resumeai.agent.planning.PlanningToolPolicyCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentToolRegistryTest {

    @Test
    void shouldResolveByExactNameAndVersion() {
        AgentToolRegistry registry = registry(allContracts());

        AgentToolDescriptor descriptor =
                registry.require("gap-analyzer", "1.0.0");

        assertThat(descriptor.contract()).isEqualTo(
                AgentToolContracts.GAP_ANALYZER
        );
    }

    @Test
    void shouldRejectUnknownNameWithoutEchoingCandidate() {
        AgentToolRegistry registry = registry(allContracts());

        assertThatThrownBy(() ->
                registry.require("private-canary-tool", "1.0.0"))
                .isInstanceOf(AgentToolRegistryException.class)
                .hasMessageNotContaining("private-canary");
    }

    @Test
    void shouldRejectUnknownVersion() {
        AgentToolRegistry registry = registry(allContracts());

        assertThatThrownBy(() -> registry.require("gap-analyzer", "9.9.9"))
                .isInstanceOf(AgentToolRegistryException.class);
    }

    @Test
    void shouldRejectDuplicateExactKeyAtStartup() {
        List<AgentToolContract> contracts = new ArrayList<>(allContracts());
        contracts.add(AgentToolContracts.GAP_ANALYZER);

        assertThatThrownBy(() -> registry(contracts))
                .isInstanceOf(AgentToolRegistryException.class)
                .hasMessageContaining("重复");
    }

    @Test
    void shouldAllowSameNameWithDifferentVersionAndRequireExactVersion() {
        AgentToolContract v2 = copy(
                AgentToolContracts.GAP_ANALYZER,
                "2.0.0",
                AgentToolContracts.GAP_ANALYZER.outputSchema()
        );
        AgentToolRegistry registry = registry(List.of(
                AgentToolContracts.GAP_ANALYZER,
                v2
        ));

        assertThat(registry.require("gap-analyzer", "1.0.0").contract())
                .isEqualTo(AgentToolContracts.GAP_ANALYZER);
        assertThat(registry.require("gap-analyzer", "2.0.0").contract())
                .isEqualTo(v2);
    }

    @Test
    void shouldProduceStableHashRegardlessOfBeanOrder() {
        List<AgentToolContract> first = allContracts();
        List<AgentToolContract> reversed = new ArrayList<>(first);
        java.util.Collections.reverse(reversed);

        assertThat(registry(first).registryHash())
                .isEqualTo(registry(reversed).registryHash())
                .matches("[0-9a-f]{64}");
    }

    @Test
    void shouldExposeSortedImmutableDescriptors() {
        AgentToolRegistry registry = registry(allContracts());

        assertThat(registry.descriptors())
                .extracting(item -> item.key().name())
                .isSorted();
        assertThatThrownBy(() -> registry.descriptors().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldRejectMalformedToolKey() {
        assertThatThrownBy(() -> new AgentToolKey("https://evil", "1.0.0"))
                .isInstanceOf(AgentToolRegistryException.class);
        assertThatThrownBy(() -> new AgentToolKey("safe-tool", "latest"))
                .isInstanceOf(AgentToolRegistryException.class);
    }

    @Test
    void shouldRejectIncompleteContractAtStartup() {
        AgentToolContract invalid = new AgentToolContract(
                "invalid-tool",
                "1.0.0",
                "",
                "output",
                "1.0.0",
                "input.json",
                "output.json"
        );

        assertThatThrownBy(() -> registry(List.of(invalid)))
                .isInstanceOf(AgentToolRegistryException.class)
                .hasMessageContaining("inputSchema");
    }

    @Test
    void shouldFailCatalogStartupWhenRequiredToolIsMissing() {
        AgentToolRegistry registry = registry(List.of(
                AgentToolContracts.JD_ANALYZER,
                AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR,
                AgentToolContracts.GAP_ANALYZER
        ));

        assertThatThrownBy(() -> new PlanningToolPolicyCatalog(registry))
                .isInstanceOf(AgentToolRegistryException.class);
    }

    @Test
    void shouldFailCatalogStartupWhenRegisteredSchemaDrifts() {
        List<AgentToolContract> contracts = new ArrayList<>(allContracts());
        contracts.set(
                0,
                copy(
                        AgentToolContracts.JD_ANALYZER,
                        "1.0.0",
                        "career-agent.drifted-output"
                )
        );
        AgentToolRegistry registry = registry(contracts);

        assertThatThrownBy(() -> new PlanningToolPolicyCatalog(registry))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("契约");
    }

    @Test
    void shouldAcceptAllSixFrozenBusinessTools() {
        PlanningToolPolicyCatalog catalog =
                new PlanningToolPolicyCatalog(registry(allContracts()));

        assertThat(catalog.policies()).hasSize(6);
        assertThat(catalog.registryHash()).matches("[0-9a-f]{64}");
    }

    @Test
    void shouldRegisterA4ContractsWithoutReinterpretingV3Contracts() {
        AgentToolRegistry registry = registry(List.of(
                AgentToolContracts.STRUCTURE_FACT_CHECKER,
                AgentToolContracts.REPORT_ASSEMBLER,
                AgentToolContracts.EVIDENCE_FACT_CHECKER,
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        ));

        assertThat(registry.require("structure-fact-checker", "1.0.0")
                .contract()).isEqualTo(
                AgentToolContracts.STRUCTURE_FACT_CHECKER
        );
        assertThat(registry.require("evidence-fact-checker", "2.0.0")
                .contract()).isEqualTo(
                AgentToolContracts.EVIDENCE_FACT_CHECKER
        );
        assertThat(registry.require(
                "fact-gated-report-assembler",
                "2.0.0"
        ).contract()).isEqualTo(
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        );
    }

    private AgentToolRegistry registry(List<AgentToolContract> contracts) {
        List<AgentTool<?, ?>> tools = new ArrayList<>();
        contracts.forEach(contract -> tools.add(new StubTool(contract)));
        return new AgentToolRegistry(tools);
    }

    private List<AgentToolContract> allContracts() {
        return List.of(
                AgentToolContracts.JD_ANALYZER,
                AgentToolContracts.RESUME_EVIDENCE_EXTRACTOR,
                AgentToolContracts.GAP_ANALYZER,
                AgentToolContracts.RESUME_DRAFT_GENERATOR,
                AgentToolContracts.STRUCTURE_FACT_CHECKER,
                AgentToolContracts.REPORT_ASSEMBLER,
                AgentToolContracts.EVIDENCE_FACT_CHECKER,
                AgentToolContracts.FACT_GATED_REPORT_ASSEMBLER
        );
    }

    private AgentToolContract copy(
            AgentToolContract source,
            String version,
            String outputSchema
    ) {
        return new AgentToolContract(
                source.toolName(),
                version,
                source.inputSchema(),
                outputSchema,
                source.schemaVersion(),
                source.inputSchemaResource(),
                source.outputSchemaResource()
        );
    }

    private static final class StubTool implements AgentTool<Object, Object> {
        private final AgentToolContract contract;

        private StubTool(AgentToolContract contract) {
            this.contract = contract;
        }

        @Override
        public AgentToolContract contract() {
            return contract;
        }

        @Override
        public Class<Object> inputType() {
            return Object.class;
        }

        @Override
        public Class<Object> outputType() {
            return Object.class;
        }

        @Override
        public Object execute(AgentToolContext context, Object input) {
            return input;
        }
    }
}
