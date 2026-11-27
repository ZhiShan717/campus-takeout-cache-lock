package com.example.takeoutguard;

import com.example.takeoutguard.config.RedisConfig;
import com.example.takeoutguard.lock.RedisLockUtil;
import com.example.takeoutguard.lock.TwoThreadLockDemo;
import com.example.takeoutguard.model.Dish;
import com.example.takeoutguard.repository.DishRepository;
import com.example.takeoutguard.service.DishQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CacheAndLockIntegrationTest {
    private final String prefix = "lab:guard:it:" + UUID.randomUUID() + ":";
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate strings;
    private RedisTemplate<String, Object> objects;
    private EmbeddedDatabase database;
    private DishRepository repository;
    private DishQueryService dishQueryService;
    private RedisLockUtil locks;

    @BeforeAll
    void connectToRealRedisAndH2() {
        RedisStandaloneConfiguration server = new RedisStandaloneConfiguration(
                setting("spring.data.redis.host", "REDIS_HOST", "127.0.0.1"),
                Integer.parseInt(setting("spring.data.redis.port", "REDIS_PORT", "6379")));
        server.setDatabase(Integer.parseInt(setting("spring.data.redis.database", "REDIS_DATABASE", "0")));
        String password = setting("spring.data.redis.password", "REDIS_PASSWORD", "");
        if (!password.isEmpty()) {
            server.setPassword(password);
        }
        LettuceClientConfiguration client = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofSeconds(3))
                .shutdownTimeout(Duration.ZERO)
                .build();
        connectionFactory = new LettuceConnectionFactory(server, client);
        connectionFactory.afterPropertiesSet();
        strings = new StringRedisTemplate(connectionFactory);
        objects = new RedisConfig().redisTemplate(connectionFactory);
        locks = new RedisLockUtil(strings);
        try (RedisConnection connection = connectionFactory.getConnection()) {
            assertEquals("PONG", connection.ping());
        }
        database = new EmbeddedDatabaseBuilder()
                .setName("guard-test-" + UUID.randomUUID())
                .setType(EmbeddedDatabaseType.H2)
                .setScriptEncoding("UTF-8")
                .addScript("schema.sql")
                .addScript("data.sql")
                .build();
    }

    @BeforeEach
    void createServiceWithFreshQueryCounter() {
        repository = new DishRepository(new JdbcTemplate(database));
        dishQueryService = new DishQueryService(objects, repository, prefix);
    }

    @AfterEach
    void deleteOnlyThisTestsRedisKeys() {
        if (strings != null) {
            strings.delete(List.of(
                    prefix + "cache:dish:d101",
                    prefix + "cache:dish:missing",
                    prefix + "lock:ownership",
                    prefix + "lock:expiry",
                    prefix + "lock:race"));
        }
    }

    @AfterAll
    void closeRealConnections() {
        try {
            if (database != null) {
                database.shutdown();
            }
        } finally {
            if (connectionFactory != null) {
                connectionFactory.destroy();
            }
        }
    }

    @Test
    void existingDishQueriesH2OnceThenReadsTypedJsonCacheWithTenMinuteTtl() throws Exception {
        Dish first = dishQueryService.queryDish("d101");
        assertNotNull(first);
        assertEquals("宫保鸡丁饭", first.getName());
        assertEquals(0, new BigDecimal("18.50").compareTo(first.getPrice()));
        assertEquals(1, repository.getQueryCount());

        Dish second = dishQueryService.queryDish("d101");
        assertNotNull(second);
        assertEquals(first.getId(), second.getId());
        assertEquals(1, repository.getQueryCount());
        String key = prefix + "cache:dish:d101";
        assertInstanceOf(Dish.class, objects.opsForValue().get(key));
        String json = strings.opsForValue().get(key);
        assertNotNull(json);
        assertEquals(Dish.class.getName(), new ObjectMapper().readTree(json).path("@class").asText());
        assertTtl(key, 590, 600);
    }

    @Test
    void missingDishCachesNullMarkerForTwoMinutesAndSkipsRepeatedDatabaseLookup() {
        assertNull(dishQueryService.queryDish("missing"));
        assertEquals(1, repository.getQueryCount());
        String key = prefix + "cache:dish:missing";
        assertEquals(DishQueryService.NULL_MARKER, objects.opsForValue().get(key));
        assertEquals("\"__NULL_DISH__\"", strings.opsForValue().get(key));
        assertTtl(key, 110, 120);

        assertNull(dishQueryService.queryDish("missing"));
        assertEquals(1, repository.getQueryCount());
        assertTtl(key, 110, 120);
    }

    @Test
    void lockIsNonReentrantAndWrongTokenCannotDeleteItsOwner() {
        String key = prefix + "lock:ownership";
        String token = UUID.randomUUID().toString();
        assertTrue(locks.tryLock(key, token, 30));
        assertTtl(key, 25, 30);
        assertFalse(locks.tryLock(key, token, 30));
        assertFalse(locks.unlock(key, UUID.randomUUID().toString()));
        assertEquals(token, strings.opsForValue().get(key));
        assertTrue(locks.unlock(key, token));
        assertNull(strings.opsForValue().get(key));
    }

    @Test
    void expiredOwnerCannotDeleteALockReacquiredWithANewToken() throws InterruptedException {
        String key = prefix + "lock:expiry";
        String oldToken = UUID.randomUUID().toString();
        assertTrue(locks.tryLock(key, oldToken, 1));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (Boolean.TRUE.equals(strings.hasKey(key)) && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertFalse(Boolean.TRUE.equals(strings.hasKey(key)), "The first lease should expire");
        String newToken = UUID.randomUUID().toString();
        assertTrue(locks.tryLock(key, newToken, 30));
        assertFalse(locks.unlock(key, oldToken));
        assertEquals(newToken, strings.opsForValue().get(key));
        assertTtl(key, 25, 30);
        assertTrue(locks.unlock(key, newToken));
    }

    @Test
    void twoThreadsContendBeforeTheWinnerReleasesTheLock() throws Exception {
        String key = prefix + "lock:race";
        TwoThreadLockDemo.Result result = new TwoThreadLockDemo(locks, strings).run(key, 30);
        assertEquals(2, result.attempts().size());
        assertEquals(1, result.attempts().stream().filter(TwoThreadLockDemo.Attempt::acquired).count());
        assertFalse(result.winner().wrongTokenUnlock());
        assertTrue(result.winner().ownerTokenRemains());
        assertTrue(result.winner().ownerUnlock());
        assertNull(strings.opsForValue().get(key));
    }

    private void assertTtl(String key, long minimum, long maximum) {
        Long ttl = strings.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(ttl);
        assertTrue(ttl >= minimum && ttl <= maximum, "Unexpected TTL for " + key + ": " + ttl);
    }

    private String setting(String property, String environment, String defaultValue) {
        String value = System.getProperty(property);
        if (value == null) {
            value = System.getenv(environment);
        }
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
