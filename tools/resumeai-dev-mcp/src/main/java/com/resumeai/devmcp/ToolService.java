package com.resumeai.devmcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class ToolService {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final Pattern LOCAL_TEST_DB_URL = Pattern.compile(
            "(?i)^jdbc:mysql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/([A-Za-z0-9_]+)(?:\\?.*)?$");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([\\\"']?[A-Za-z0-9_.-]*(?:password|passwd|secret|token|api[-_]?key|access[-_]?key|private[-_]?key)[A-Za-z0-9_.-]*[\\\"']?\\s*[:=]\\s*(?!System\\.getenv\\s*\\()(?:[\\\"']?))([^\\\"'\\s,;}]+)");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Set<String> SENSITIVE_FILE_NAMES = Set.of(
            ".env", "application.yml", "application.yaml", "application.properties",
            "bootstrap.yml", "bootstrap.yaml", "bootstrap.properties", "credentials", "credential",
            "secrets", "secret", "passwords", "password", "id_rsa", "id_ed25519", "private_key",
            "private-key", "authorized_keys");
    private static final List<String> SENSITIVE_SUFFIXES = List.of(
            ".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".crt", ".cer", ".der", ".token", ".secret");
    private static final String ALLOWED_TEST_SCHEMA = "resume_ai";
    private static final int MAX_RESULT_CHARS = 30_000;
    private static final int MAX_READ_FILE_BYTES = 256 * 1024;
    private final ObjectMapper mapper;
    private final Path projectRoot;
    private final Path logRoot;

    ToolService(ObjectMapper mapper) {
        this.mapper = mapper;
        this.projectRoot = configuredPath("MCP_PROJECT_ROOT", Paths.get("."));
        this.logRoot = configuredLogPath();
    }

    ObjectNode listTools() {
        ObjectNode result = mapper.createObjectNode();
        ArrayNode tools = result.putArray("tools");
        tools.add(tool("project.search_code", "Search source files under the configured project root.", schema(
                property("keyword", "string", true, "Text to search for"),
                property("path", "string", false, "Optional relative directory under the project root"))));
        tools.add(tool("project.read_file", "Read a UTF-8 text file under the configured project root.", schema(
                property("path", "string", true, "Relative file path"))));
        tools.add(tool("docker.status", "List local Docker containers and their status.", schema()));
        tools.add(tool("logs.query", "Search recent text logs under MCP_LOG_ROOT.", schema(
                property("service", "string", true, "Service name or log filename stem"),
                property("keyword", "string", false, "Optional text filter"),
                property("maxLines", "integer", false, "Maximum matching lines, 1-500"))));
        tools.add(tool("database.schema", "Read table and column metadata from the configured MySQL test database.", schema(
                property("table", "string", false, "Optional table name"))));
        tools.add(tool("database.query_resume", "Read a safe summary of one resume from the configured test database.", schema(
                property("resumeId", "integer", true, "Resume identifier"))));
        return result;
    }

    ObjectNode call(JsonNode params) throws Exception {
        String name = requiredText(params, "name");
        JsonNode arguments = params.path("arguments");
        if (!arguments.isObject()) arguments = mapper.createObjectNode();
        long start = System.currentTimeMillis();
        String text;
        try {
            text = switch (name) {
                case "project.search_code" -> searchCode(arguments);
                case "project.read_file" -> readFile(arguments);
                case "docker.status" -> dockerStatus();
                case "logs.query" -> queryLogs(arguments);
                case "database.schema" -> databaseSchema(arguments);
                case "database.query_resume" -> queryResume(arguments);
                default -> throw new IllegalArgumentException("Unknown tool: " + name);
            };
        } finally {
            System.err.printf("tool=%s durationMs=%d%n", name, System.currentTimeMillis() - start);
        }
        ObjectNode result = mapper.createObjectNode();
        ArrayNode content = result.putArray("content");
        content.addObject().put("type", "text").put("text", trim(text));
        result.put("isError", false);
        return result;
    }

    private String searchCode(JsonNode args) throws IOException {
        String keyword = requiredText(args, "keyword");
        if (keyword.length() > 200) throw new IllegalArgumentException("keyword is too long");
        Path base = resolveProjectPath(args.path("path").asText(""));
        List<String> hits = new ArrayList<>();
        try (var files = Files.walk(base)) {
                    files.filter(Files::isRegularFile)
                    .filter(this::isTextFile)
                    .filter(file -> !isSensitivePath(file))
                    .sorted()
                    .forEach(file -> {
                        if (hits.size() >= 200) return;
                        try {
                            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                            for (int i = 0; i < lines.size() && hits.size() < 200; i++) {
                                if (lines.get(i).toLowerCase().contains(keyword.toLowerCase())) {
                                    hits.add(projectRoot.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
                                }
                            }
                        } catch (IOException ignored) {
                            // Skip binary, unreadable, or concurrently changed files.
                        }
                    });
        }
        return hits.isEmpty() ? "No matches found." : String.join("\n", hits);
    }

    private String readFile(JsonNode args) throws IOException {
        Path file = resolveProjectPath(requiredText(args, "path"));
        if (isSensitivePath(file)) throw new IllegalArgumentException("File is blocked by MCP security policy");
        if (!Files.isRegularFile(file)) throw new IllegalArgumentException("File does not exist: " + args.path("path").asText());
        if (Files.size(file) > MAX_READ_FILE_BYTES) throw new IllegalArgumentException("File is larger than 256 KB");
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private String dockerStatus() throws IOException, InterruptedException {
        ProcessResult result = run("docker", "ps", "--format", "{{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}");
        if (result.exitCode != 0) throw new IllegalStateException("docker ps failed: " + result.output);
        return result.output.isBlank() ? "No running containers." : result.output;
    }

    private String queryLogs(JsonNode args) throws IOException {
        String service = requiredText(args, "service");
        if (!IDENTIFIER.matcher(service).matches()) throw new IllegalArgumentException("service must be a simple name");
        String keyword = args.path("keyword").asText("").toLowerCase();
        int maxLines = Math.max(1, Math.min(500, args.path("maxLines").asInt(100)));
        List<Path> candidates = new ArrayList<>();
        Path direct = logRoot.resolve(service + ".log").normalize();
        if (direct.startsWith(logRoot) && Files.isRegularFile(direct) && isRealPathWithin(direct, logRoot)) candidates.add(direct);
        Path directory = logRoot.resolve(service).normalize();
        if (directory.startsWith(logRoot) && Files.isDirectory(directory)) {
            try (var files = Files.walk(directory, 2)) {
                files.filter(Files::isRegularFile).filter(this::isTextFile)
                        .filter(file -> isRealPathWithin(file, logRoot)).forEach(candidates::add);
            }
        }
        if (candidates.isEmpty()) return "No log file found under " + logRoot;
        List<String> lines = new ArrayList<>();
        for (Path file : candidates) {
            List<String> fileLines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = Math.max(0, fileLines.size() - 2000); i < fileLines.size() && lines.size() < maxLines; i++) {
                String line = fileLines.get(i);
                if (keyword.isBlank() || line.toLowerCase().contains(keyword)) lines.add(file.getFileName() + ": " + line);
            }
        }
        return lines.isEmpty() ? "No matching log lines." : String.join("\n", lines);
    }

    private String databaseSchema(JsonNode args) throws SQLException {
        try (Connection connection = dbConnection()) {
            String table = args.path("table").asText("");
            if (!table.isBlank() && !IDENTIFIER.matcher(table).matches()) throw new IllegalArgumentException("table must be a simple name");
            String sql = "SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY "
                    + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND (? = '' OR TABLE_NAME = ?) ORDER BY TABLE_NAME, ORDINAL_POSITION LIMIT 500";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, table);
                statement.setString(2, table);
                try (ResultSet rows = statement.executeQuery()) {
                    StringBuilder result = new StringBuilder("TABLE\tCOLUMN\tTYPE\tNULLABLE\tKEY\n");
                    while (rows.next()) result.append(rows.getString(1)).append('\t').append(rows.getString(2)).append('\t')
                            .append(rows.getString(3)).append('\t').append(rows.getString(4)).append('\t').append(rows.getString(5)).append('\n');
                    return result.toString();
                }
            }
        }
    }

    private String queryResume(JsonNode args) throws SQLException {
        long resumeId = args.path("resumeId").asLong(0);
        if (resumeId <= 0) throw new IllegalArgumentException("resumeId must be a positive integer");
        String sql = "SELECT id, owner_username, original_filename, status, score, create_time, update_time "
                + "FROM resumes WHERE id = ? LIMIT 1";
        try (Connection connection = dbConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, resumeId);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) return "Resume not found: " + resumeId;
                ObjectNode result = mapper.createObjectNode();
                result.put("id", row.getLong("id"));
                result.put("ownerUsername", row.getString("owner_username"));
                result.put("originalFilename", row.getString("original_filename"));
                result.put("status", row.getString("status"));
                if (row.getObject("score") == null) result.putNull("score");
                else result.put("score", row.getBigDecimal("score"));
                result.put("createdAt", String.valueOf(row.getObject("create_time")));
                result.put("updatedAt", String.valueOf(row.getObject("update_time")));
                return result.toString();
            }
        }
    }

    private Connection dbConnection() throws SQLException {
        String url = System.getenv("MCP_DB_URL");
        String user = System.getenv("MCP_DB_USER");
        String password = System.getenv("MCP_DB_PASSWORD");
        if (isBlank(url) || isBlank(user) || isBlank(password)) {
            throw new IllegalStateException("MCP_DB_URL, MCP_DB_USER and MCP_DB_PASSWORD are required");
        }
        var matcher = LOCAL_TEST_DB_URL.matcher(url.trim());
        if (!matcher.matches() || !ALLOWED_TEST_SCHEMA.equalsIgnoreCase(matcher.group(1))) {
            throw new IllegalStateException("MCP database must be the local test database resume_ai");
        }
        Connection connection = DriverManager.getConnection(url, user, password);
        try {
            connection.setReadOnly(true);
            if (!connection.isReadOnly()) throw new SQLException("MCP database connection is not read-only");
            validateReadOnlyGrant(connection);
            return connection;
        } catch (SQLException | RuntimeException ex) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // Preserve the original security validation failure.
            }
            throw ex;
        }
    }

    private Path resolveProjectPath(String requested) {
        Path resolved = requested == null || requested.isBlank() ? projectRoot : projectRoot.resolve(requested).normalize();
        if (!resolved.startsWith(projectRoot)) throw new IllegalArgumentException("Path is outside MCP_PROJECT_ROOT");
        if (!isRealPathWithin(resolved, projectRoot)) throw new IllegalArgumentException("Path is outside MCP_PROJECT_ROOT");
        return resolved;
    }

    private boolean isTextFile(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".java") || name.endsWith(".xml") || name.endsWith(".yml") || name.endsWith(".yaml")
                || name.endsWith(".properties") || name.endsWith(".json") || name.endsWith(".md") || name.endsWith(".sql")
                || name.endsWith(".log") || name.endsWith(".txt") || name.endsWith(".js") || name.endsWith(".ts")
                || name.endsWith(".toml") || name.endsWith(".ps1") || name.endsWith(".sh")
                || name.equals("dockerfile") || name.equals(".gitignore");
    }

    private boolean isSensitivePath(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(projectRoot) || !isRealPathWithin(normalized, projectRoot)) return true;
        Path relative = projectRoot.relativize(normalized);
        for (Path part : relative) {
            String name = part.toString().toLowerCase(Locale.ROOT);
            if (name.equals(".env") || name.startsWith(".env.")) return true;
            if (SENSITIVE_FILE_NAMES.contains(name)) return true;
            if (name.startsWith("application-") && (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".properties"))) {
                return true;
            }
            if (SENSITIVE_SUFFIXES.stream().anyMatch(name::endsWith)) return true;
        }
        return false;
    }

    private Path configuredLogPath() {
        Path defaultRoot = projectRoot.resolve("backend").resolve("logs").toAbsolutePath().normalize();
        Path configured = configuredPath("MCP_LOG_ROOT", defaultRoot);
        if (!configured.startsWith(defaultRoot)) {
            throw new IllegalStateException("MCP_LOG_ROOT must be under backend\\logs");
        }
        if (Files.exists(configured) && !isRealPathWithin(configured, defaultRoot)) {
            throw new IllegalStateException("MCP_LOG_ROOT must resolve under backend\\logs");
        }
        return configured;
    }

    private boolean isRealPathWithin(Path candidate, Path root) {
        if (Files.isSymbolicLink(candidate)) return false;
        try {
            Path candidateReal = Files.exists(candidate)
                    ? candidate.toRealPath()
                    : candidate.toAbsolutePath().normalize();
            Path rootReal = Files.exists(root)
                    ? root.toRealPath()
                    : root.toAbsolutePath().normalize();
            return candidateReal.startsWith(rootReal);
        } catch (IOException ex) {
            return false;
        }
    }

    private void validateReadOnlyGrant(Connection connection) throws SQLException {
        boolean hasSelect = false;
        boolean hasWritePrivilege = false;
        try (Statement statement = connection.createStatement();
             ResultSet grants = statement.executeQuery("SHOW GRANTS FOR CURRENT_USER()")) {
            while (grants.next()) {
                String grant = grants.getString(1).toLowerCase(Locale.ROOT);
                hasSelect |= grant.contains("select");
                hasWritePrivilege |= grant.contains("all privileges") || grant.contains("insert")
                        || grant.contains("update") || grant.contains("delete") || grant.contains("create")
                        || grant.contains("alter") || grant.contains("drop") || grant.contains("grant option");
            }
        }
        if (!hasSelect || hasWritePrivilege) {
            throw new SQLException("MCP database account must have SELECT-only privileges");
        }
    }

    private Path configuredPath(String variable, Path fallback) {
        String value = System.getenv(variable);
        return Paths.get(value == null || value.isBlank() ? fallback.toString() : value).toAbsolutePath().normalize();
    }

    private String requiredText(JsonNode node, String name) {
        String value = node.path(name).asText("").trim();
        if (value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private String trim(String value) {
        if (value == null) return "";
        String redacted = redact(value);
        return redacted.length() <= MAX_RESULT_CHARS ? redacted : redacted.substring(0, MAX_RESULT_CHARS) + "\n...[truncated]";
    }

    private String redact(String value) {
        String redacted = SECRET_ASSIGNMENT.matcher(value).replaceAll("$1[REDACTED]");
        return BEARER_TOKEN.matcher(redacted).replaceAll("$1[REDACTED]");
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private ObjectNode tool(String name, String description, ObjectNode inputSchema) {
        ObjectNode tool = mapper.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", inputSchema);
        return tool;
    }

    private ObjectNode schema(ObjectNode... properties) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode fields = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        for (ObjectNode property : properties) {
            String name = property.remove("__name").asText();
            boolean isRequired = property.remove("__required").asBoolean(false);
            fields.set(name, property);
            if (isRequired) required.add(name);
        }
        return schema;
    }

    private ObjectNode property(String name, String type, boolean required, String description) {
        ObjectNode property = mapper.createObjectNode();
        property.put("__name", name);
        property.put("__required", required);
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    private ProcessResult run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output;
        output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exitCode = process.waitFor();
        return new ProcessResult(exitCode, output.trim());
    }

    private record ProcessResult(int exitCode, String output) {}
}
