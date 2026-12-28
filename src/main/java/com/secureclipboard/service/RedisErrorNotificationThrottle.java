package com.secureclipboard.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;

/**
 * Redis-backed, atomic throttle shared by all application instances. A Redis
 * outage deliberately fails open: the in-memory throttle still protects the
 * current instance and the primary application flow continues.
 */
@Component
@ConditionalOnBean(name = "redisTemplate")
@ConditionalOnProperty(name = "app.telegram.distributed-error-throttle-enabled", havingValue = "true", matchIfMissing = true)
public class RedisErrorNotificationThrottle implements ErrorNotificationThrottle {
    private static final Logger log = LoggerFactory.getLogger(RedisErrorNotificationThrottle.class);
    private static final String KEY_PREFIX = "cb:error-notification:";
    private static final byte[] MARKER = "1".getBytes(StandardCharsets.UTF_8);

    private final RedisTemplate<String, byte[]> redisTemplate;

    public RedisErrorNotificationThrottle(RedisTemplate<String, byte[]> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean tryAcquire(String fingerprint, Duration retryWindow) {
        try {
            return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key(fingerprint), MARKER, retryWindow));
        } catch (RuntimeException e) {
            log.warn("Redis error-notification throttle unavailable; using local fallback: {}", e.getMessage());
            return true;
        }
    }

    @Override
    public void markDelivered(String fingerprint, Duration throttleWindow) {
        try {
            if (!Boolean.TRUE.equals(redisTemplate.expire(key(fingerprint), throttleWindow))) {
                log.warn("Could not extend Redis error-notification throttle after delivery");
            }
        } catch (RuntimeException e) {
            log.warn("Could not update Redis error-notification throttle after delivery: {}", e.getMessage());
        }
    }

    private static String key(String fingerprint) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(fingerprint.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
