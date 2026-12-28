/*
 * 规格依据：
 * - spec/04-order-spec.md TMO-004（每秒扫描、到期后最多 5 秒内释放）
 * - spec/10-concurrency-and-test-design.md §6（后台调度与测试可关闭）
 */
package com.replica12306.config;

import com.replica12306.service.OrderCleanupService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration
public class SchedulingConfig {

    @Bean
    public SchedulingConfigurer cleanupScheduler(OrderCleanupService cleanupService, AppProperties properties) {
        return new SchedulingConfigurer() {
            @Override
            public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
                if (properties.getCleanup().isEnabled()) {
                    taskRegistrar.addFixedDelayTask(cleanupService::cleanupExpiredOrders,
                            properties.getOrder().getCleanupInterval());
                }
            }
        };
    }
}
