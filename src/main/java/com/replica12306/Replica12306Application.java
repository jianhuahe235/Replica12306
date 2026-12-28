/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §3（Spring Boot 3.x + MyBatis + MySQL）
 * - spec/04-order-spec.md §5、TMO-004（后台自动清理）
 * - spec/09-api-and-web-spec.md §6（Spring Boot 托管静态网页）
 * - spec/10-concurrency-and-test-design.md §6、§7（调度与配置）
 */
package com.replica12306;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class Replica12306Application {

    public static void main(String[] args) {
        SpringApplication.run(Replica12306Application.class, args);
    }
}
