/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §5 DOM-003（固定 Asia/Shanghai）
 * - spec/04-order-spec.md TMO-001、TMO-002（到期只看服务器时钟）
 * - spec/09-api-and-web-spec.md §2（API 日期时间带 +08:00 偏移）
 * - spec/10-concurrency-and-test-design.md §6（使用注入的可控 Clock）
 */
package com.replica12306.service;

import com.replica12306.config.AppProperties;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Component
public class TimeService {

    private final Clock clock;
    private final ZoneId zoneId;

    public TimeService(Clock clock, AppProperties properties) {
        this.clock = clock;
        this.zoneId = ZoneId.of(properties.getTimeZone());
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public OffsetDateTime offset(LocalDateTime localDateTime) {
        return localDateTime.atZone(zoneId).toOffsetDateTime();
    }
}
