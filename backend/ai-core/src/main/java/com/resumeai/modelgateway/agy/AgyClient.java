package com.resumeai.modelgateway.agy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.modelgateway.deepseek.DeepSeekChatResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 调用本机 agy 命令行的模型客户端，只用于本地开发。 */
@Component
@Slf4j
public class AgyClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String command;
    private final int timeoutSeconds;

    /** 指定 agy 程序路径和单次调用的最长等待秒数。 */
    public AgyClient(
            @Value("${agy.command:${LOCALAPPDATA:}/agy/bin/agy.exe}") String command,
            @Value("${agy.timeout-seconds:45}") int timeoutSeconds
    ) {
        this.command = command;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** 请求 agy 返回 JSON 文本，失败或超时抛异常；agy 不支持设置温度和输出长度。 */
    public DeepSeekChatResult chatJson(String model, String systemPrompt, String userPrompt) {
        Process process = start(model);
        try {
            String prompt = systemPrompt + "\n不要调用任何工具，直接输出 JSON。\n\n" + userPrompt;
            String output = CompletableFuture.supplyAsync(() -> exchange(process, prompt))
                    .get(timeoutSeconds, TimeUnit.SECONDS);
            return parse(output);
        } catch (TimeoutException exception) {
            log.warn("agy 超时，可能在等连不上的 MCP 服务：event=agy_timeout model={} timeoutSeconds={}", model, timeoutSeconds);
            throw new IllegalStateException("agy timed out", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("agy interrupted", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("agy output unreadable", exception);
        } finally {
            process.destroyForcibly();
        }
    }

    /** 启动 agy；在临时目录运行，不加载项目里的规则文件。 */
    private Process start(String model) {
        try {
            return new ProcessBuilder(command, "--print=", "--input-format", "stream-json", "--output-format", "stream-json",
                    "--model", model, "--sandbox", "--disable-slash-commands")
                    .directory(new File(System.getProperty("java.io.tmpdir")))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException exception) {
            log.warn("agy 启动失败：event=agy_start_failed command={}", command);
            throw new UncheckedIOException(exception);
        }
    }

    /** 写入提示词并读完输出；简历不可信，只走标准输入，放进命令行参数可能被当成启动参数。 */
    private String exchange(Process process, String prompt) {
        try (OutputStream input = process.getOutputStream()) {
            MAPPER.writeValue(input, Map.of("event", "user", "message", Map.of("role", "user", "content", prompt)));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        try {
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** 从逐行输出的事件里取最后的结果。 */
    private DeepSeekChatResult parse(String output) {
        JsonNode result = output.lines().map(this::readLine)
                .filter(line -> "result".equals(line.path("event").asText()))
                .findFirst().map(line -> line.path("result"))
                .orElseThrow(() -> new IllegalStateException("agy returned no result"));
        String content = result.path("response").asText();
        if (!"SUCCESS".equals(result.path("status").asText()) || content.isBlank()) {
            log.warn("agy 返回失败：event=agy_failed status={} error={}", result.path("status").asText(), result.path("error").asText());
            throw new IllegalStateException("agy returned no content");
        }
        JsonNode usage = result.path("usage");
        return new DeepSeekChatResult(content, new DeepSeekChatResult.ProviderUsage(
                usage.path("input_tokens").asInt(), usage.path("output_tokens").asInt(), usage.path("total_tokens").asInt()));
    }

    /** 解析一行事件；不是 JSON 的提示行当作空事件跳过。 */
    private JsonNode readLine(String line) {
        try {
            return MAPPER.readTree(line);
        } catch (IOException exception) {
            return MAPPER.createObjectNode();
        }
    }
}
