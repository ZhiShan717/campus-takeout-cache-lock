package com.example.takeoutguard.lock;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Component
public class TwoThreadLockDemo {
    private final RedisLockUtil locks;
    private final StringRedisTemplate redisTemplate;

    public TwoThreadLockDemo(RedisLockUtil locks, StringRedisTemplate redisTemplate) {
        this.locks = locks;
        this.redisTemplate = redisTemplate;
    }

    public Result run(String key, long leaseSeconds) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch attempted = new CountDownLatch(2);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<Attempt> first = workers.submit(
                    () -> attempt("worker-1", key, leaseSeconds, ready, start, attempted));
            Future<Attempt> second = workers.submit(
                    () -> attempt("worker-2", key, leaseSeconds, ready, start, attempted));
            if (!ready.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Both lock workers did not become ready");
            }
            start.countDown();
            List<Attempt> attempts = List.of(
                    first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            long acquired = attempts.stream().filter(Attempt::acquired).count();
            if (acquired != 1) {
                throw new IllegalStateException("Expected one lock winner, got " + acquired);
            }
            Attempt winner = attempts.stream().filter(Attempt::acquired).findFirst().orElseThrow();
            return new Result(attempts, winner);
        } finally {
            start.countDown();
            workers.shutdownNow();
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Lock workers did not terminate");
            }
        }
    }

    private Attempt attempt(String worker, String key, long leaseSeconds,
                            CountDownLatch ready, CountDownLatch start,
                            CountDownLatch attempted) throws InterruptedException {
        String token = UUID.randomUUID().toString();
        ready.countDown();
        boolean acquired;
        try {
            start.await();
            acquired = locks.tryLock(key, token, leaseSeconds);
        } finally {
            attempted.countDown();
        }
        if (!acquired) {
            return new Attempt(worker, token, false, false, false, false);
        }

        boolean wrongTokenUnlock;
        boolean ownerTokenRemains;
        boolean ownerUnlock;
        try {
            if (!attempted.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Both lock attempts did not complete");
            }
            wrongTokenUnlock = locks.unlock(key, UUID.randomUUID().toString());
            ownerTokenRemains = token.equals(redisTemplate.opsForValue().get(key));
        } finally {
            ownerUnlock = locks.unlock(key, token);
        }
        return new Attempt(worker, token, true, wrongTokenUnlock, ownerTokenRemains, ownerUnlock);
    }

    public record Attempt(String worker, String token, boolean acquired,
                          boolean wrongTokenUnlock, boolean ownerTokenRemains,
                          boolean ownerUnlock) {
    }

    public record Result(List<Attempt> attempts, Attempt winner) {
    }
}
