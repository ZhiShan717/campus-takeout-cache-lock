package com.example.takeoutguard.lock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "demo.lock", havingValue = "true")
public class LockDemoRunner implements CommandLineRunner {
    private final TwoThreadLockDemo demo;
    private final String key;

    public LockDemoRunner(TwoThreadLockDemo demo,
                          @Value("${app.redis.key-prefix}") String keyPrefix) {
        this.demo = demo;
        String normalizedPrefix = keyPrefix.endsWith(":") ? keyPrefix : keyPrefix + ":";
        this.key = normalizedPrefix + "lock:two-thread";
    }

    @Override
    public void run(String... args) throws Exception {
        TwoThreadLockDemo.Result result = demo.run(key, 30);
        System.out.println("LOCK_DEMO_KEY=" + key);
        for (TwoThreadLockDemo.Attempt attempt : result.attempts()) {
            System.out.printf("%s token=%s tryLock=%s%n",
                    attempt.worker(), attempt.token(), attempt.acquired());
        }
        TwoThreadLockDemo.Attempt winner = result.winner();
        System.out.println("winner=" + winner.worker());
        System.out.println("acquired_count=" + result.attempts().stream()
                .filter(TwoThreadLockDemo.Attempt::acquired).count());
        System.out.println("wrong_token_unlock=" + winner.wrongTokenUnlock());
        System.out.println("owner_token_remains=" + winner.ownerTokenRemains());
        System.out.println("owner_unlock=" + winner.ownerUnlock());
        if (winner.wrongTokenUnlock() || !winner.ownerTokenRemains() || !winner.ownerUnlock()) {
            throw new IllegalStateException("Lock ownership verification failed");
        }
    }
}
