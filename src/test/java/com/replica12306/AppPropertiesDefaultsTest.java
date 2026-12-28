/*
 * 规格依据：
 * - spec/04-order-spec.md TMO-003（默认 TTL 15 分钟、可配置）
 * - spec/10-concurrency-and-test-design.md §6、§9（默认配置值）
 * - spec/06-test-cases.md TC-TMO-003-01
 * 本测试是纯配置对象单元测试，不启动数据库；真实测试 profile 覆盖为 30 秒的用例见
 * OrderCreationIntegrationTest（createdAt/expiresAt 断言）。
 */
package com.replica12306;

import com.replica12306.config.AppProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("配置默认值单元测试")
class AppPropertiesDefaultsTest {

    @Test
    @DisplayName("TC-TMO-003-01：默认支付时限为 15 分钟；清理周期、幂等保留与重试参数符合 10 技术设计")
    void defaultPropertiesMatchConfirmedBaseline() {
        AppProperties properties = new AppProperties();

        assertEquals(Duration.ofMinutes(15), properties.getOrder().getTtl());
        assertEquals(Duration.ofSeconds(1), properties.getOrder().getCleanupInterval());
        assertEquals(Duration.ofHours(24), properties.getIdempotency().getRetention());
        assertEquals(5, properties.getTx().getMaxAttempts());
        assertEquals(Duration.ofMillis(20), properties.getTx().getBaseBackoff());
        assertEquals("Asia/Shanghai", properties.getTimeZone());
    }
}
