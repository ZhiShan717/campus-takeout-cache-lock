package com.example.takeoutguard.lock;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class RedisLockUtil {
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            else
                return 0
            end
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisLockUtil(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public boolean tryLock(String key, String token, long seconds) {
        Assert.hasText(key, "Lock key must not be blank");
        Assert.hasText(token, "Lock token must not be blank");
        Assert.isTrue(seconds > 0, "Lock lease must be positive");
        return Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(key, token, seconds, TimeUnit.SECONDS));
    }

    public boolean unlock(String key, String token) {
        Assert.hasText(key, "Lock key must not be blank");
        Assert.hasText(token, "Lock token must not be blank");
        Long deleted = redisTemplate.execute(UNLOCK_SCRIPT, List.of(key), token);
        return Long.valueOf(1).equals(deleted);
    }
}
