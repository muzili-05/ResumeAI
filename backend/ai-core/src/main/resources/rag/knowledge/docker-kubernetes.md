# Docker 与 Kubernetes：镜像、探针、资源限制与发布

## Dockerfile 分层缓存与多阶段构建

Dockerfile 每条指令产生一层，某一层变化会让后续层的缓存失效，所以通常先复制依赖描述文件并下载依赖，再复制源代码。多阶段构建在一个阶段用 JDK 和 Maven 编译，在最终阶段只复制 jar 到精简的 JRE 镜像，减少镜像体积和攻击面。镜像中不应写入密钥，应通过环境变量或密钥管理注入；以非 root 用户运行能降低被入侵后的影响。

## Kubernetes 存活、就绪与启动探针

livenessProbe 判断容器是否需要重启，readinessProbe 判断实例是否可以接收流量，startupProbe 给启动慢的应用留出时间，在它成功前不执行存活检查。存活探针不应依赖数据库等外部服务，否则外部故障会导致所有实例被反复重启；就绪探针可以反映依赖是否可用。Spring Boot Actuator 提供 liveness 和 readiness 健康组，可分别映射到两种探针。

## 容器资源 requests、limits 与 OOMKilled

requests 是调度时预留的资源，limits 是容器能使用的上限。内存超过 limit 时容器会被内核杀掉，状态显示 OOMKilled、退出码 137，这和 JVM 抛出 OutOfMemoryError 不同。JVM 需要感知容器内存，常用 -XX:MaxRAMPercentage 让堆只占容器内存的一部分，为元空间、线程栈和直接内存留出空间。CPU 超过 limit 会被限流变慢，而不会被杀掉。

## 滚动发布与优雅停机

Kubernetes Deployment 默认滚动更新，通过 maxSurge 和 maxUnavailable 控制新旧实例替换节奏，新实例就绪后才逐步下线旧实例。停止 Pod 时先发送 SIGTERM，等待宽限期后再强制杀掉；Spring Boot 配置 server.shutdown=graceful 可在收到信号后停止接收新请求并等待处理中的请求完成。从负载均衡摘除有延迟，可用 preStop 短暂等待。发布失败可通过 rollout undo 回退。

### Docker Compose 编排与数据卷

Docker Compose 用一个文件定义多个服务、网络和数据卷，同一网络内的服务可以用服务名互相访问。数据库等有状态服务必须挂载数据卷，否则删除容器会丢失数据。depends_on 默认只保证启动顺序，不保证依赖已经可用，需要配合 healthcheck 和 condition: service_healthy，或在应用中重试连接。Compose 适合单机部署和本地开发，不提供跨主机调度。

## 参考来源

- [Docker 多阶段构建](https://docs.docker.com/build/building/multi-stage/)
- [配置存活、就绪和启动探针](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/)
- [容器资源管理](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/)
