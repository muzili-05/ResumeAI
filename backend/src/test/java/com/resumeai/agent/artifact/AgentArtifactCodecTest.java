package com.resumeai.agent.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.entity.AgentArtifactEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/** Artifact 规范化、哈希校验和类型读取测试。 */
class AgentArtifactCodecTest {
    private AgentArtifactCodec codec;

    @BeforeEach
    void setUp() {
        codec = new AgentArtifactCodec(new ObjectMapper().findAndRegisterModules());
    }

    @Test
    void shouldProduceTheSameHashForSemanticallyEqualObjectsWithDifferentFieldOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("z", 3);
        first.put("nested", orderedMap("beta", 2, "alpha", 1));

        Map<String, Object> second = new LinkedHashMap<>();
        second.put("nested", orderedMap("alpha", 1, "beta", 2));
        second.put("z", 3);

        AgentArtifactCodec.EncodedArtifact firstEncoded = codec.encode(first);
        AgentArtifactCodec.EncodedArtifact secondEncoded = codec.encode(second);

        assertThat(firstEncoded.contentJson())
                .isEqualTo("{\"nested\":{\"alpha\":1,\"beta\":2},\"z\":3}");
        assertThat(firstEncoded).isEqualTo(secondEncoded);
        assertThat(firstEncoded.contentHash()).hasSize(64);
    }

    @Test
    void shouldCanonicalizeObjectsInsideArraysWithoutChangingArrayOrder() {
        AgentArtifactCodec.EncodedArtifact encoded = codec.encode(Map.of(
                "items",
                List.of(
                        orderedMap("z", 1, "a", 2),
                        orderedMap("z", 3, "a", 4)
                )
        ));

        assertThat(encoded.contentJson())
                .isEqualTo("{\"items\":[{\"a\":2,\"z\":1},{\"a\":4,\"z\":3}]}");
    }

    @Test
    void shouldReadAnArtifactOnlyAfterItsHashHasBeenVerified() {
        AgentArtifactCodec.EncodedArtifact encoded =
                codec.encode(new SampleReport("Java 后端", 88));
        AgentArtifactEntity artifact = artifact(91L, encoded);

        JsonNode json = codec.readVerified(artifact);
        SampleReport report = codec.readVerified(artifact, SampleReport.class);

        assertThat(json.get("role").asText()).isEqualTo("Java 后端");
        assertThat(report).isEqualTo(new SampleReport("Java 后端", 88));
    }

    @Test
    void shouldRejectContentChangedAfterCheckpointCreation() {
        AgentArtifactCodec.EncodedArtifact encoded =
                codec.encode(new SampleReport("Java 后端", 88));
        AgentArtifactEntity artifact = artifact(91L, encoded);
        artifact.setContentJson("{\"role\":\"伪造岗位\",\"score\":88}");

        assertThatIllegalStateException()
                .isThrownBy(() -> codec.readVerified(artifact))
                .withMessageContaining("完整性校验失败")
                .withMessageContaining("91");
    }

    @Test
    void shouldRejectMalformedArtifactJson() {
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setId(92L);
        artifact.setContentJson("{not-json");
        artifact.setContentHash("irrelevant");

        assertThatIllegalStateException()
                .isThrownBy(() -> codec.readVerified(artifact))
                .withMessageContaining("无法读取 Agent 产物")
                .withMessageContaining("92");
    }

    private AgentArtifactEntity artifact(
            long id,
            AgentArtifactCodec.EncodedArtifact encoded
    ) {
        AgentArtifactEntity artifact = new AgentArtifactEntity();
        artifact.setId(id);
        artifact.setContentJson(encoded.contentJson());
        artifact.setContentHash(encoded.contentHash());
        return artifact;
    }

    private Map<String, Integer> orderedMap(
            String firstKey,
            int firstValue,
            String secondKey,
            int secondValue
    ) {
        Map<String, Integer> value = new LinkedHashMap<>();
        value.put(firstKey, firstValue);
        value.put(secondKey, secondValue);
        return value;
    }

    private record SampleReport(String role, int score) {
    }
}
