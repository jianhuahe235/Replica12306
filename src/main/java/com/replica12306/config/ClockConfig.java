/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §5 DOM-003（业务时区固定 Asia/Shanghai）
 * - spec/04-order-spec.md TMO-001、TMO-002（到期判断只看服务器时钟）
 * - spec/10-concurrency-and-test-design.md §6（注入可控 Clock）
 */
package com.replica12306.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class ClockConfig {

    @Bean
    public Clock clock(AppProperties properties) {
        return Clock.system(ZoneId.of(properties.getTimeZone()));
    }
}
