# Web 鉴权与安全：Session、JWT、密码存储与常见攻击

## Session 与 JWT 登录态的取舍

Session 把登录状态存在服务端，浏览器只持有 Session ID，多实例部署时需要共享存储（如 Redis）；JWT 把用户标识和过期时间放在签名后的令牌里，服务端无需保存状态即可校验。JWT 的问题是签发后无法主动失效，退出登录、改密码和封禁需要黑名单、令牌版本号，或采用短有效期访问令牌加刷新令牌。把 JWT 存进 Redis 做校验，本质上又回到了有状态。

## JWT 结构与签名校验

JWT 由 header、payload、signature 三段 Base64URL 编码组成，payload 只是编码不是加密，任何人都能解码看到内容，所以不能放密码等敏感信息。服务端必须校验签名、固定允许的算法（拒绝 alg 为 none）和 exp 过期时间。HS256 使用共享密钥，密钥泄露后可伪造任意令牌；RS256 用私钥签名、公钥校验，适合多个服务只需要验签的场景。

## 密码存储：BCrypt 与加盐哈希

密码不能明文或用 MD5、SHA-1 等快速哈希存储，彩虹表和 GPU 可以快速破解。应使用 BCrypt、Argon2 等带盐的慢哈希，每个密码随机加盐，并可调整计算成本。Spring Security 的 BCryptPasswordEncoder 会把盐和成本写进结果字符串。前端用 RSA 加密密码再传输可以避免明文出现在日志里，但不能替代 HTTPS，也不能替代服务端哈希存储。

## Spring Security 过滤器链与 401、403

Spring Security 通过一串过滤器处理请求，自定义 JWT 认证通常继承 OncePerRequestFilter，从请求头取出令牌、校验后把认证信息放进 SecurityContextHolder，后续授权判断据此进行。未认证访问受保护资源应返回 401，已认证但权限不足返回 403。前后端分离项目通常关闭基于 Session 的表单登录和 CSRF 防护，并设置无状态会话策略。

## SQL 注入、XSS 与 CSRF 防护

SQL 注入源于把用户输入拼进 SQL，MyBatis 中 #{} 使用预编译参数，${} 是字符串直接替换，排序字段等必须用 ${} 的地方要做白名单校验。XSS 是把恶意脚本注入页面，防护靠输出时转义、避免 v-html 渲染不可信内容和设置 CSP。CSRF 利用浏览器自动携带 Cookie 冒用身份，令牌放在 Authorization 请求头时不会被自动携带，Cookie 方案可用 SameSite 和 CSRF Token 防护。

### 登录限流与暴力破解防护

登录接口应按账号和来源 IP 分别限制失败次数，超过阈值后要求验证码或临时锁定，并记录安全日志。错误提示不要区分“用户不存在”和“密码错误”，避免被用来枚举账号。限流计数可放在 Redis 中并设置过期时间。按 IP 限流时要注意代理后的真实 IP 来源，X-Forwarded-For 只有在可信代理设置时才可信。

## 参考来源

- [RFC 7519 JSON Web Token](https://datatracker.ietf.org/doc/html/rfc7519)
- [OWASP 密码存储速查表](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- [OWASP SQL 注入防护速查表](https://cheatsheetseries.owasp.org/cheatsheets/SQL_Injection_Prevention_Cheat_Sheet.html)
