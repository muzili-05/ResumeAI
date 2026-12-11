# Java 线程池与并发工具：参数、拒绝策略和超时

## ThreadPoolExecutor 核心参数与任务提交顺序

ThreadPoolExecutor 的核心参数包括核心线程数、最大线程数、空闲存活时间、工作队列、线程工厂和拒绝策略。提交任务时，运行线程少于核心线程数会先创建新线程；达到核心数后任务进入队列；队列已满且线程数小于最大线程数时才创建非核心线程；仍无法接收时触发拒绝策略。因此使用无界队列时最大线程数基本不起作用。简历写“使用线程池”时，应追问参数如何确定以及队列满了会发生什么。

### 有界队列、拒绝策略与 Executors 的风险

Executors.newFixedThreadPool 使用容量为 Integer.MAX_VALUE 的 LinkedBlockingQueue，任务堆积可能耗尽内存；newCachedThreadPool 的最大线程数为 Integer.MAX_VALUE，突发流量可能创建大量线程。生产代码通常显式创建有界队列。默认拒绝策略 AbortPolicy 抛出 RejectedExecutionException；CallerRunsPolicy 让提交线程自己执行任务，可形成反压，但会拖慢调用方。拒绝发生时应有日志、指标和明确的业务返回。

### 线程池大小估算与业务隔离

CPU 密集型任务的线程数通常接近 CPU 核数，I/O 密集型任务可以更多，经验公式只是起点，最终以压测下的吞吐、延迟和资源占用决定。调用外部 AI 接口、发送邮件和处理核心交易的任务应使用不同线程池隔离，避免慢依赖占满共享线程导致其他功能不可用。线程名应带业务前缀，方便在 jstack 中定位。没有压测记录时，不能声称线程数“经过调优”。

## CompletableFuture 编排、超时与异常

CompletableFuture.supplyAsync 不指定执行器时使用 ForkJoinPool.commonPool，阻塞型 I/O 任务应传入专用线程池。Java 9 起可用 orTimeout 让结果超时完成为异常，或用 completeOnTimeout 给出默认值；超时只结束等待，不会自动取消已经发出的 HTTP 请求，底层客户端仍需配置连接和读取超时。exceptionally 与 handle 用于处理异常，join 会把异常包装为 CompletionException。

### ThreadLocal 与线程池复用的上下文泄漏

线程池中的线程会被复用，ThreadLocal 中的值如果不在 finally 中 remove，可能泄漏到下一个任务，造成用户身份串号或内存占用。日志 MDC 里的 traceId 也依赖 ThreadLocal，切换到异步线程后需要显式传递。InheritableThreadLocal 只在创建线程时复制值，对复用线程的线程池无效。面试可追问：异步任务里拿到的当前用户从哪里来。

## synchronized、ReentrantLock 与 AQS

synchronized 由 JVM 实现，进入和退出代码块自动加锁释放；ReentrantLock 基于 AQS，支持可中断获取、tryLock 超时、公平锁和多个 Condition，但必须在 finally 中 unlock。两者都是可重入锁，只在单个 JVM 内有效，多实例部署时不能用来保护共享数据库状态。CountDownLatch、Semaphore 也基于 AQS，分别用于等待多个任务完成和限制并发数量。

## 参考来源

- [ThreadPoolExecutor API](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html)
- [CompletableFuture API](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CompletableFuture.html)
