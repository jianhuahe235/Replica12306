/*
 * 规格依据：
 * - spec/04-order-spec.md TMO-001、TMO-002（服务端时钟决定到期）
 * - spec/05-test-strategy.md TST-003（测试使用可控时间源，不真实等待）
 * - spec/10-concurrency-and-test-design.md §6（注入 Clock）
 */
package com.replica12306.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

public final class MutableClock extends Clock {

    private final ZoneId zone;
    private volatile Instant instant;
    private final ThreadLocal<Instant> threadInstant = new ThreadLocal<>();

    public MutableClock(LocalDateTime initial, ZoneId zone) {
        this.zone = zone;
        this.instant = initial.atZone(zone).toInstant();
    }

    public void set(LocalDateTime localDateTime) {
        this.instant = localDateTime.atZone(zone).toInstant();
    }

    public void advance(Duration duration) {
        this.instant = this.instant.plus(duration);
    }

    /**
     * 只在当前线程临时覆盖时间，用于模拟“支付看到到期前、清理想看到到期后”的切换瞬间。
     * 使用后必须在 finally 中调用 clearThreadTime()，避免线程池复用污染其它请求。
     */
    public void setThreadTime(LocalDateTime localDateTime) {
        threadInstant.set(localDateTime.atZone(zone).toInstant());
    }

    public void clearThreadTime() {
        threadInstant.remove();
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("MutableClock only supports the test zone");
    }

    @Override
    public Instant instant() {
        Instant threadValue = threadInstant.get();
        return threadValue != null ? threadValue : instant;
    }
}
