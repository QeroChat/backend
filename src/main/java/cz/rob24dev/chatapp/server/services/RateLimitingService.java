/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services;

import io.github.bucket4j.Bucket;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class RateLimitingService {

    @Value("${qero.rate-limit.capacity:1000}")
    private long capacity;

    private final Map<String, Bucket> cache = new ConcurrentHashMap<>();

    @Value("${qero.rate-limit.messages-burst:10}")
    private long messagesBurst;
    @Value("${qero.rate-limit.messages-per-minute:30}")
    private long messagesPerMinute;
    private final Map<UUID, Bucket> messageBuckets = new ConcurrentHashMap<>();

    public boolean tryConsumeMessage(UUID userId) {
        return messageBuckets.computeIfAbsent(userId, _ -> Bucket.builder()
                        .addLimit(limit -> limit.capacity(messagesBurst).refillGreedy(messagesPerMinute, Duration.ofMinutes(1)))
                        .build())
                .tryConsume(1);
    }

    private Bucket createNewBucket() {
        return Bucket.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(1, Duration.ofSeconds(1)))
                .build();
    }

    public Bucket resolveBucket(String key) {
        return cache.computeIfAbsent(key, _ -> createNewBucket());
    }

    @Scheduled(fixedDelay = 300_000)
    public void evictIdleBuckets() {
        int before = cache.size();
        cache.entrySet().removeIf(entry -> entry.getValue().getAvailableTokens() >= capacity);
        messageBuckets.entrySet().removeIf(entry -> entry.getValue().getAvailableTokens() >= messagesBurst);
        int removed = before - cache.size();
        if (removed > 0) log.debug("Rate limit: {} buckets released", removed);
    }
}
