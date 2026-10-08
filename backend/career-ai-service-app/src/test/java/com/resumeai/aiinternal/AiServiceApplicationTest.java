package com.resumeai.aiinternal;

import com.careerai.AiServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = AiServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ai.runtime.internal-token=01234567890123456789012345678901",
                "ai.model-gateway.provider=local-demo",
                "rag.enabled=false"
        }
)
class AiServiceApplicationTest {
    /** 业务基础设施的代表类；AI 应用的依赖树不应包含其中任何一个。 */
    private static final List<String> BUSINESS_INFRASTRUCTURE_CLASSES = List.of(
            "com.mysql.cj.jdbc.Driver",
            "com.baomidou.mybatisplus.core.mapper.BaseMapper",
            "org.flywaydb.core.Flyway",
            "org.springframework.data.redis.connection.RedisConnectionFactory",
            "org.springframework.amqp.rabbit.core.RabbitTemplate",
            "io.jsonwebtoken.Jwts",
            "org.apache.pdfbox.Loader"
    );

    @Autowired
    private ApplicationContext context;
    @Autowired
    private TestRestTemplate restTemplate;
    @LocalServerPort
    private int port;

    @Test
    void startsWithoutBusinessInfrastructure() {
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBean(AiInternalController.class)).isNotNull();
        assertThat(BUSINESS_INFRASTRUCTURE_CLASSES)
                .filteredOn(name -> ClassUtils.isPresent(name, getClass().getClassLoader()))
                .isEmpty();
    }

    @Test
    void rejectsInternalRequestWithoutServiceToken() {
        var response = restTemplate.postForEntity(
                "http://localhost:" + port + "/internal/v1/resume/parse",
                Map.of("resumeText", "Java developer resume"),
                String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody()).contains("UNAUTHORIZED");
    }
}
