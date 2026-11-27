package com.example.takeoutguard.service;

import com.example.takeoutguard.model.Dish;
import com.example.takeoutguard.repository.DishRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.time.Duration;

@Service
public class DishQueryService {
    public static final Duration DISH_TTL = Duration.ofMinutes(10);
    public static final Duration NULL_TTL = Duration.ofMinutes(2);
    public static final String NULL_MARKER = "__NULL_DISH__";

    private final RedisTemplate<String, Object> redisTemplate;
    private final DishRepository repository;
    private final String keyPrefix;

    public DishQueryService(RedisTemplate<String, Object> redisTemplate,
                            DishRepository repository,
                            @Value("${app.redis.key-prefix}") String keyPrefix) {
        Assert.hasText(keyPrefix, "Redis key prefix must not be blank");
        this.redisTemplate = redisTemplate;
        this.repository = repository;
        this.keyPrefix = keyPrefix.endsWith(":") ? keyPrefix : keyPrefix + ":";
    }

    public Dish queryDish(String id) {
        Assert.hasText(id, "Dish id must not be blank");
        String key = keyPrefix + "cache:dish:" + id;
        Object cached = redisTemplate.opsForValue().get(key);
        if (NULL_MARKER.equals(cached)) {
            return null;
        }
        if (cached instanceof Dish dish) {
            return dish;
        }
        if (cached != null) {
            throw new IllegalStateException("Unexpected cached type for dish " + id);
        }

        Dish dish = repository.findById(id);
        if (dish == null) {
            redisTemplate.opsForValue().set(key, NULL_MARKER, NULL_TTL);
            return null;
        }
        redisTemplate.opsForValue().set(key, dish, DISH_TTL);
        return dish;
    }
}
