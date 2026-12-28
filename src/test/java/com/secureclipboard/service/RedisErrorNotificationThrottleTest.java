package com.secureclipboard.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisErrorNotificationThrottleTest {
    @Test
    @SuppressWarnings("unchecked")
    void acquiresAtomicallyAndExtendsTtlAfterDelivery() {
        RedisTemplate<String, byte[]> template = mock(RedisTemplate.class);
        ValueOperations<String, byte[]> values = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), any(byte[].class), any(Duration.class))).thenReturn(true);
        when(template.expire(anyString(), any(Duration.class))).thenReturn(true);
        RedisErrorNotificationThrottle throttle = new RedisErrorNotificationThrottle(template);

        assertThat(throttle.tryAcquire("same error", Duration.ofSeconds(60))).isTrue();
        throttle.markDelivered("same error", Duration.ofSeconds(600));

        verify(values).setIfAbsent(anyString(), any(byte[].class), any(Duration.class));
        verify(template).expire(anyString(), any(Duration.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureFailsOpenToLocalThrottle() {
        RedisTemplate<String, byte[]> template = mock(RedisTemplate.class);
        ValueOperations<String, byte[]> values = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), any(byte[].class), any(Duration.class)))
                .thenThrow(new IllegalStateException("Redis is down"));

        assertThat(new RedisErrorNotificationThrottle(template)
                .tryAcquire("same error", Duration.ofSeconds(60))).isTrue();
    }
}
