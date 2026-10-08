# MySQL：联合索引、事务隔离与并发更新

## MySQL 联合索引与左前缀

联合索引 (user_id, status, created_at) 的列顺序应结合过滤条件、排序和数据分布设计。按 user_id，或按 user_id 与 status 查询，符合该索引的左前缀；仅按 status 查询不能直接按相同方式利用其左前缀定位。是否最终使用索引及采用何种扫描方式由优化器和实际条件决定，不宜断言“少了首列就绝不使用索引”。不能把给每个过滤列各建单列索引视为等价替代。

### MySQL 慢 SQL 优化与 EXPLAIN 证据

慢 SQL 排查先固定 SQL、参数、数据规模及已有索引，再读取 EXPLAIN 执行计划，核对访问方式、候选与实际索引、预计扫描行数和排序信息。执行计划中的估算不等于真实耗时。优化后应在可比负载下比较响应时间、扫描情况和写入成本，避免只以“出现了索引名”认定成功。简历仅写 MySQL CRUD，不能据此判定已经满足 JD 中的慢查询优化子要求。

## InnoDB 事务隔离、MVCC 与锁定读

InnoDB 支持不同隔离级别，默认隔离级别是 REPEATABLE READ，但应用和会话可以改动，排查时应确认实际设置。在 REPEATABLE READ 下，普通一致性读通常使用首次一致性读建立的快照；READ COMMITTED 下，每次一致性读建立新快照。MVCC 不表示所有读取都不加锁：SELECT FOR UPDATE 等锁定读与普通快照读语义不同，应结合业务操作分析。

### InnoDB 行锁、范围锁与条件更新

InnoDB 的加锁范围受索引、查询条件和隔离级别影响；唯一索引的唯一值等值查找与范围查询可能有不同的加锁行为，不能仅凭 WHERE 中出现主键字段就断言只锁一行。库存扣减可使用带库存充足条件的 UPDATE，并检查受影响行数；乐观锁可使用版本号条件并递增版本。条件更新失败需要明确重读、返回冲突或有限重试，不能静默报告成功。

### InnoDB 死锁诊断与事务重试

并发事务可能形成循环等待，InnoDB 会选择事务回滚以解除死锁。应保留死锁信息，检查访问索引、持锁顺序和事务长度；可通过统一更新顺序、缩短事务及合适索引降低冲突。需要重试时以完整业务事务为边界，并确保外部副作用可安全处理；不能只盲目重试最后一条 SQL。验证需要两个并发会话或针对性测试，单线程成功不能证明并发不变量成立。

## 参考来源

- [MySQL 官方手册：多列索引](https://docs.oracle.com/cd/E17952_01/mysql-8.4-en/multiple-column-indexes.html)
- [MySQL 官方手册：InnoDB 事务隔离级别](https://docs.oracle.com/cd/E17952_01/mysql-8.4-en/innodb-transaction-isolation-levels.html)
- [MySQL 官方手册：死锁处理与减少冲突](https://docs.oracle.com/cd/E17952_01/mysql-8.4-en/innodb-deadlocks-handling.html)
