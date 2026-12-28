package com.secureclipboard.service;

import java.time.Duration;

/** Optional distributed coordination for error-notification throttling. */
public interface ErrorNotificationThrottle {
    /** @return true when this instance owns the next delivery attempt. */
    boolean tryAcquire(String fingerprint, Duration retryWindow);

    /** Extends a successful delivery from the retry window to the throttle window. */
    void markDelivered(String fingerprint, Duration throttleWindow);
}
