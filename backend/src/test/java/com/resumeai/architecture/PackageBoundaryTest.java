package com.resumeai.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 防止已清理的包边界在后续开发中重新退化。 */
class PackageBoundaryTest {
    private final Path javaRoot = locateJavaRoot();

    @Test
    void agentServiceRootShouldNotContainDirectJavaFiles() throws IOException {
        Path legacyService = javaRoot.resolve("com/resumeai/agent/service");
        if (!Files.exists(legacyService)) {
            return;
        }

        try (var files = Files.list(legacyService)) {
            List<Path> javaFiles = files
                    .filter(path -> path.toString().endsWith(".java"))
                    .toList();
            assertThat(javaFiles)
                    .as("Agent service classes must live in a service subpackage, not agent.service root")
                    .isEmpty();
        }
    }

    @Test
    void modelGatewayMustNotDependOnAnalysisImplementation() throws IOException {
        Path modelGateway = javaRoot.resolve("com/resumeai/modelgateway");
        try (var files = Files.walk(modelGateway)) {
            List<Path> violations = files
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(this::importsAnalysisImplementation)
                    .toList();
            assertThat(violations)
                    .as("modelgateway is infrastructure and must not import analysis implementation")
                    .isEmpty();
        }
    }

    private boolean importsAnalysisImplementation(Path path) {
        try {
            return Files.readString(path).contains("import com.resumeai.analysis.");
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot inspect " + path, exception);
        }
    }

    private Path locateJavaRoot() {
        Path workingDirectory = Path.of(System.getProperty("user.dir"));
        Path fromRepositoryRoot = workingDirectory.resolve("backend/src/main/java");
        if (Files.isDirectory(fromRepositoryRoot)) {
            return fromRepositoryRoot;
        }
        Path fromBackendModule = workingDirectory.resolve("src/main/java");
        if (Files.isDirectory(fromBackendModule)) {
            return fromBackendModule;
        }
        throw new IllegalStateException("Cannot locate backend Java sources from " + workingDirectory);
    }
}
