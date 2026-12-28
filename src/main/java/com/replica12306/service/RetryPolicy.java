/*
 * 规格依据：
 * - spec/10-concurrency-and-test-design.md §5、§9（默认最多 5 次尝试，基础退避 20/40/80/160ms + 0~20ms 抖动）
 */
package com.replica12306.service;

import com.replica12306.config.AppProperties;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

@Component
public class RetryPolicy {

    private final AppProperties properties;

    public RetryPolicy(AppProperties properties) {
        this.properties = properties;
    }

    public int maxAttempts() {
        return Math.max(1, properties.getTx().getMaxAttempts());
    }

    /**
     * 在第 failedAttempt 次失败后休眠（从 1 开始）；基础退避指数增长并叠加 0~20ms 抖动。
     * 规格：spec/10-concurrency-and-test-design.md §5。
     */
    public void sleepBeforeNextAttempt(int failedAttempt) {
        long baseMillis = Math.max(0, properties.getTx().getBaseBackoff().toMillis());
        long exponential = baseMillis << Math.min(failedAttempt - 1, 20);
        long jitter = ThreadLocalRandom.current().nextLong(0, 21);
        sleep(exponential + jitter);
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during transaction retry backoff", e);
        }
    }
}
