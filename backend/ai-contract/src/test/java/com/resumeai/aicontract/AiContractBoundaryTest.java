package com.resumeai.aicontract;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** 契约包只能依赖 JDK 与 Jakarta Validation，保证后续可以原样迁入独立 Maven 模块。 */
class AiContractBoundaryTest {
    private static final Path CONTRACT_SOURCES = Path.of("src/main/java/com/resumeai/aicontract");
    private static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?([\\w.]+)");
    private static final List<String> ALLOWED_PREFIXES = List.of(
            "java.", "jakarta.validation.", "com.resumeai.aicontract.");

    @Test
    void contractPackageOnlyDependsOnJdkAndValidation() throws IOException {
        try (Stream<Path> files = Files.list(CONTRACT_SOURCES)) {
            List<String> violations = files.flatMap(AiContractBoundaryTest::disallowedImports).toList();
            assertThat(violations).isEmpty();
        }
    }

    @Test
    void contractPackageContainsOnlyContractTypes() throws IOException {
        try (Stream<Path> files = Files.list(CONTRACT_SOURCES)) {
            assertThat(files.map(file -> file.getFileName().toString()))
                    .containsExactlyInAnyOrder("AiContract.java", "AiModels.java",
                            "KnowledgeDeleteRequest.java", "KnowledgeIndexRequest.java",
                            "RagSearchRequest.java", "RagSearchResult.java");
        }
    }

    private static Stream<String> disallowedImports(Path file) {
        try {
            return Files.readAllLines(file).stream()
                    .map(IMPORT::matcher)
                    .filter(Matcher::find)
                    .map(matcher -> matcher.group(1))
                    .filter(name -> ALLOWED_PREFIXES.stream().noneMatch(name::startsWith))
                    .map(name -> file.getFileName() + " -> " + name);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
