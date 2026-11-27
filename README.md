# 校园外卖缓存防穿透与分布式锁作业

项目使用 Spring Boot 3.5.0、Java 21、Spring Data Redis、Lettuce、JdbcTemplate 和 H2。依赖由 Maven 管理。`schema.sql` 与 `data.sql` 初始化真实的 H2 内存关系数据库，包含菜品 `d101`、`宫保鸡丁饭`、价格 `18.50`。

## 菜品查询与空值缓存

`DishQueryService.queryDish` 依次执行以下操作。

1. 读取 `lab:guard:cache:dish:{id}`。
2. 缓存为 `Dish` 时直接返回对象，缓存为空值标记时直接返回 `null`。
3. 缓存未命中时，`DishRepository` 使用带参数的 SQL 经 JdbcTemplate 查询 H2。
4. 查询到菜品，将对象缓存 10 分钟。查询不到时，保存 `__NULL_DISH__` 标记并设置 2 分钟有效期。

`RedisConfig` 使用 `RedisTemplate<String, Object>`，key/hashKey 为 StringRedisSerializer，value/hashValue 为 GenericJackson2JsonRedisSerializer。JSON 类型信息用于恢复真实的 `Dish` JavaBean。空标记在 redis-cli 中显示为 JSON 字符串 `"__NULL_DISH__"`。

空值缓存可抑制同一不存在 ID 在标记有效期内反复访问数据库。首次并发未命中时，多个请求仍可能各自查询数据库。

| 方法 | 路径 | 返回内容 |
| --- | --- | --- |
| GET | `/api/dishes/{id}` | 查询到返回 200 与 Dish，查询不到返回 404 |
| GET | `/api/demo/db-query-count` | 当前应用进程通过 Repository 发起的真实查询次数 `{"count":N}` |

查询计数由 Repository 中的 AtomicInteger 记录。该计数接口本身读取内存计数，不发起数据库查询。

## 带租期的 Redis 锁

`RedisLockUtil` 提供 `tryLock(key, token, seconds)` 与 `unlock(key, token)`。

- 获取锁使用 StringRedisTemplate 的 `setIfAbsent(key, token, seconds, TimeUnit.SECONDS)`，把键不存在条件和租期放在一次原子写入中。
- 解锁使用 Lua，在 Redis 中原子比较持有者 token，相同才执行 DEL，返回是否实际删除。
- 调用方每次独立获取锁应新生成 UUID token。同一个 token 对同一把已存在的锁再次调用 tryLock 也会失败，工具不提供可重入语义。
- 工具使用固定租期，不自动续期。业务应在租期内完成，超期后其他调用方可以获取该键。演示针对当前 Redis 实例上的租期与所有者校验。

`TwoThreadLockDemo` 由两个工作线程使用 CountDownLatch 统一起跑。获锁线程等待两次尝试都结束后才释放，确保测试实际覆盖同一把尚未释放的锁。获锁线程还验证错误 token 解锁失败、所有者 token 保留、所有者解锁成功。测试与命令行演示复用该类。

## 编译与真实集成测试

需要可连接的 Redis。下面的示例在 Linux Shell 中执行，本次实验 Redis 地址为 `127.0.0.1:16379`。

没有 Redis 实例时，可先用 Docker 创建本次演示实例：

```bash
docker run -d --name cache-lock-redis -p 127.0.0.1:16379:6379 redis:7
```

查询次数演示使用新建 Redis 实例中的未缓存菜品 ID；重复演示时，可等缓存过期或更换键前缀，并相应调整 redis-cli 检查的键名。

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export REDIS_HOST=127.0.0.1
export REDIS_PORT=16379
mvn -B verify
```

测试直接连接真实 Redis 与独立 H2 数据库，使用随机 `lab:guard:it:<UUID>:` 前缀并清理五个明确的测试键。五项测试分别验证正常缓存、空值缓存、非重入与错误 token、旧租期过期后的新持有者保护、两个线程同时争抢。正常数据 TTL 检查范围为 590 至 600 秒，空标记为 110 至 120 秒，锁检查真实租期。

Redis 连接失败会使测试失败。测试不使用模拟数据库或模拟 Redis。连接还可通过 `REDIS_PASSWORD`、`REDIS_DATABASE` 或 `-Dspring.data.redis.*` 指定。

## 启动 HTTP 演示

```bash
export SERVER_PORT=18080
java -jar target/app.jar
```

默认应用端口为 8080，Redis 默认为 `127.0.0.1:6379`。`REDIS_KEY_PREFIX` 可修改应用键前缀，默认值为 `lab:guard:`。应用启动时 H2 数据库重新初始化，数据库查询计数从 0 开始。

在另一个终端验证正常缓存。对比两次请求前后的计数，第二次应命中缓存。

```bash
curl --noproxy '*' http://127.0.0.1:18080/api/demo/db-query-count
curl --noproxy '*' -i http://127.0.0.1:18080/api/dishes/d101
curl --noproxy '*' -i http://127.0.0.1:18080/api/dishes/d101
curl --noproxy '*' http://127.0.0.1:18080/api/demo/db-query-count
redis-cli -h 127.0.0.1 -p 16379 --raw GET lab:guard:cache:dish:d101
redis-cli -h 127.0.0.1 -p 16379 TTL lab:guard:cache:dish:d101
```

使用一个尚无缓存的不存在 ID 验证空值缓存，两个请求均返回 404，查询计数应只增加 1。

```bash
curl --noproxy '*' http://127.0.0.1:18080/api/demo/db-query-count
curl --noproxy '*' -i http://127.0.0.1:18080/api/dishes/d404
curl --noproxy '*' -i http://127.0.0.1:18080/api/dishes/d404
curl --noproxy '*' http://127.0.0.1:18080/api/demo/db-query-count
redis-cli -h 127.0.0.1 -p 16379 --raw GET lab:guard:cache:dish:d404
redis-cli -h 127.0.0.1 -p 16379 TTL lab:guard:cache:dish:d404
```

## 两线程锁演示

默认启动不会运行锁演示。在上述 Redis 环境变量已设置的终端执行下列命令，应用以非 web 模式启动，演示结束后关闭上下文并退出。

```bash
java -jar target/app.jar --demo.lock=true
```

演示键为 `lab:guard:lock:two-thread`，租期为 30 秒。日志打印两位 worker 的实际 token 与 tryLock 结果、实际 winner、获锁数量，以及 wrong_token_unlock、owner_token_remains、owner_unlock 的实际布尔结果。两位 worker 谁获锁由真实竞争决定。

## 官方参考

- [ValueOperations 3.5.0](https://docs.spring.io/spring-data/redis/docs/3.5.0/api/org/springframework/data/redis/core/ValueOperations.html)
- [Redis 脚本执行](https://docs.spring.io/spring-data/redis/reference/redis/scripting.html)
- [Redis 锁的 token 校验与租期](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/)
