/*
 * 规格依据：
 * - spec/05-test-strategy.md TST-003（时钟可注入）
 * - spec/10-concurrency-and-test-design.md §6、§7（测试可控制业务时间）
 */
package com.replica12306.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.LocalDateTime;
import java.time.ZoneId;

@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfig {

    public static final LocalDateTime DEFAULT_T0 = LocalDateTime.of(2027, 1, 1, 0, 0, 0);
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    @Bean
    @Primary
    public MutableClock testMutableClock() {
        return new MutableClock(DEFAULT_T0, BUSINESS_ZONE);
    }
}

