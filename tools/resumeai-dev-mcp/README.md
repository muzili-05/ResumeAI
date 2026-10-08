# resumeai-dev-mcp

面向 ResumeAI 本地开发和测试环境的 Java MCP Server。当前版本使用标准输入输出（stdio），默认提供只读工具：

- `project.search_code`：在项目根目录检索代码
- `project.read_file`：读取项目内文本文件
- `docker.status`：查看本机 Docker 容器
- `logs.query`：检索配置日志目录
- `database.schema`：读取 MySQL 测试库表结构
- `database.query_resume`：通过固定查询模板读取简历摘要（不读取简历正文）

## 安全边界

- `project.read_file` 和 `project.search_code` 会拒绝 `.env`、应用运行配置、凭据、私钥、证书、密钥库等敏感路径。
- 文件、搜索结果和日志结果会对常见密码、Token、API Key、Bearer Token 做脱敏，并限制返回大小。
- `MCP_LOG_ROOT` 只能位于项目的 `backend/logs` 目录下；该目录只应保存脱敏后的开发日志。
- 数据库只允许连接本机 `resume_ai` 测试库，且必须使用具备 `SELECT` 权限的账号；连接会强制设置为只读。
- MCP 不提供任意 Shell、`docker exec`、`docker run` 或任意 SQL 工具。

## 环境要求

- Java 17+
- Maven 3.9+
- Docker（仅 `docker.status` 使用）
- MySQL 连接器只在配置数据库变量时使用

## 构建

```powershell
mvn clean package
```

生成文件：

```text
target/resumeai-dev-mcp-0.1.0-SNAPSHOT.jar
```

## 本地环境变量

```powershell
$env:MCP_PROJECT_ROOT = 'D:\MyJobSpark\careerpilot-agent'
$env:MCP_LOG_ROOT = 'D:\MyJobSpark\careerpilot-agent\backend\logs'
$env:MCP_DB_URL = 'jdbc:mysql://127.0.0.1:3306/resume_ai?useUnicode=true&characterEncoding=utf8mb4&serverTimezone=Asia/Shanghai'
$env:MCP_DB_USER = 'resumeai_mcp_readonly'
$env:MCP_DB_PASSWORD = '<set-locally-and-do-not-commit>'
```

数据库账号应该只授予本机 `resume_ai` 测试库的 `SELECT` 权限。服务启动数据库工具时会校验连接地址、只读连接和账号授权；密码只通过环境变量注入，不要写进 `application.yml` 或 Git。

## Claude Code 配置

把下面配置加入 Claude Code 的 MCP 配置，路径替换成实际 JAR 路径：

```json
{
  "mcpServers": {
    "resumeai-dev": {
      "command": "java",
      "args": [
        "-jar",
        "D:\\MyJobSpark\\careerpilot-agent\\tools\\resumeai-dev-mcp\\target\\resumeai-dev-mcp-0.1.0-SNAPSHOT.jar"
      ],
      "env": {
        "MCP_PROJECT_ROOT": "D:\\MyJobSpark\\careerpilot-agent",
        "MCP_LOG_ROOT": "D:\\MyJobSpark\\careerpilot-agent\\backend\\logs"
      }
    }
  }
}
```

也可以使用命令：

```powershell
claude mcp add resumeai-dev -- java -jar D:\MyJobSpark\careerpilot-agent\tools\resumeai-dev-mcp\target\resumeai-dev-mcp-0.1.0-SNAPSHOT.jar
```

## 协议验证

MCP 使用 JSON-RPC over stdio。可以手动发送初始化和工具列表请求：

```powershell
@'
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke-test","version":"1.0"}}}
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
'@ | java -jar target\resumeai-dev-mcp-0.1.0-SNAPSHOT.jar
```

stdout 只能输出 JSON-RPC；诊断信息写到 stderr。当前没有任意 Shell 和任意 SQL 工具，避免模型越权操作本机或生产环境。
