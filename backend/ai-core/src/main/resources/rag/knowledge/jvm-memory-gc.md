# JVM 内存、垃圾回收与线上排查

## JVM 运行时内存区域

JVM 运行时数据区主要包括堆、虚拟机栈、本地方法栈、程序计数器和元空间。对象实例通常分配在堆上，堆是垃圾回收的主要区域；每个线程有自己的虚拟机栈，递归过深会抛出 StackOverflowError；JDK 8 起类元数据放在使用本地内存的元空间，动态生成大量类可能导致 Metaspace 溢出。NIO 直接内存不在堆内，受 MaxDirectMemorySize 限制。

## 垃圾回收：可达性分析与 G1 收集器

JVM 通过从 GC Roots 出发的可达性分析判断对象是否存活，而不是引用计数。分代假设认为大多数对象朝生夕死，新生代回收频繁、老年代回收较少。JDK 9 起 G1 是默认收集器，它把堆划分为多个 Region，以可设定的停顿时间目标优先回收垃圾最多的区域。ZGC 面向更低停顿的场景。说“熟悉 GC”时，应能讲出项目使用的收集器以及为什么。

### OutOfMemoryError 排查与堆转储分析

遇到 OutOfMemoryError 先看具体类型：Java heap space、Metaspace、Direct buffer memory 和 unable to create native thread 的原因不同。可配置 -XX:+HeapDumpOnOutOfMemoryError 在溢出时自动生成堆转储，或用 jmap 导出，再用 MAT 等工具查看占用最大的对象和引用链。常见原因有无界缓存、无界队列、一次性加载大结果集和 ThreadLocal 未清理。简单调大堆只能推迟问题。

### CPU 飙高与线程栈分析

Java 进程 CPU 持续很高时，可先用 top -H -p 找到占用最高的线程，把线程 ID 转成十六进制，再在 jstack 输出中按 nid 定位对应线程栈。常见原因包括死循环、正则回溯、频繁 Full GC 和大量线程自旋。同时观察 GC 日志，排除回收线程占用 CPU 的情况。一次 jstack 只是快照，应间隔多次采样对比。

## GC 日志与调优的证据

JDK 9 起可用 -Xlog:gc* 输出统一格式的 GC 日志，关注停顿时间、回收频率、回收前后堆占用和晋升情况。调优前先确认问题是延迟还是吞吐，并保留基线数据；随意改动新生代比例或收集器参数可能让情况更糟。容器中运行时应用 MaxRAMPercentage 按容器内存限制设置堆比例。简历写“JVM 调优”需要有调优前后的指标对比。

## 参考来源

- [HotSpot 垃圾回收调优指南](https://docs.oracle.com/en/java/javase/17/gctuning/)
- [Java 故障排查指南](https://docs.oracle.com/en/java/javase/17/troubleshoot/)
