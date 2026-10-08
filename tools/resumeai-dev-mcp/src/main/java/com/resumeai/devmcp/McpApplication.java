package com.resumeai.devmcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Minimal MCP stdio server. stdout is reserved for JSON-RPC messages. */
public final class McpApplication {
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ToolService tools = new ToolService(mapper);

    public static void main(String[] args) throws Exception {
        new McpApplication().run();
    }

    private void run() throws Exception {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
             PrintWriter output = new PrintWriter(System.out, true, StandardCharsets.UTF_8)) {
            String line;
            while ((line = input.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode request;
                try {
                    request = mapper.readTree(line);
                } catch (Exception ex) {
                    writeError(output, null, -32700, "Invalid JSON: " + ex.getMessage());
                    continue;
                }
                JsonNode id = request.get("id");
                String method = request.path("method").asText("");
                if (id == null || id.isNull()) {
                    handleNotification(method);
                    continue;
                }
                try {
                    writeResult(output, id, dispatch(method, request.path("params")));
                } catch (IllegalArgumentException ex) {
                    writeError(output, id, -32602, ex.getMessage());
                } catch (Exception ex) {
                    System.err.println("MCP request failed: " + ex.getMessage());
                    writeError(output, id, -32603, "Internal MCP error");
                }
            }
        }
    }

    private void handleNotification(String method) {
        if (!"notifications/initialized".equals(method) && !"notifications/cancelled".equals(method)) {
            System.err.println("Ignored MCP notification: " + method);
        }
    }

    private JsonNode dispatch(String method, JsonNode params) throws Exception {
        return switch (method) {
            case "initialize" -> initialize(params);
            case "ping" -> mapper.createObjectNode();
            case "tools/list" -> tools.listTools();
            case "tools/call" -> tools.call(params);
            default -> throw new NoSuchMethodException("Unsupported MCP method: " + method);
        };
    }

    private ObjectNode initialize(JsonNode params) {
        ObjectNode result = mapper.createObjectNode();
        String requested = params.path("protocolVersion").asText(PROTOCOL_VERSION);
        result.put("protocolVersion", requested.isBlank() ? PROTOCOL_VERSION : requested);
        ObjectNode capabilities = result.putObject("capabilities");
        capabilities.putObject("tools");
        ObjectNode serverInfo = result.putObject("serverInfo");
        serverInfo.put("name", "resumeai-dev-mcp");
        serverInfo.put("version", "0.1.0");
        result.put("instructions", "Read-only development tools for the local ResumeAI project and Docker environment.");
        return result;
    }

    private void writeResult(PrintWriter output, JsonNode id, JsonNode result) {
        ObjectNode response = mapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id);
        response.set("result", result);
        output.println(response);
    }

    private void writeError(PrintWriter output, JsonNode id, int code, String message) {
        ObjectNode response = mapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        if (id == null) response.putNull("id"); else response.set("id", id);
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message == null ? "Unknown error" : message);
        output.println(response);
    }
}
