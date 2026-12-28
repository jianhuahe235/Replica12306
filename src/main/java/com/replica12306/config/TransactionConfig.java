/*
 * 规格依据：
 * - spec/03-inventory-spec.md INV-008、INV-009（事务原子性与并发安全）
 * - spec/04-order-spec.md ORD-010（支付与超时清理互斥）
 * - spec/10-concurrency-and-test-design.md §3、§5（READ COMMITTED、事务超时）
 * 写事务使用 READ COMMITTED；查询读取使用 REPEATABLE READ 的只读事务获得稳定快照。
 */
package com.replica12306.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class TransactionConfig {

    @Bean("writeTransactionTemplate")
    public TransactionTemplate writeTransactionTemplate(PlatformTransactionManager transactionManager,
                                                         AppProperties properties) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        template.setTimeout((int) Math.max(1, properties.getTx().getTimeout().toSeconds()));
        return template;
    }

    @Bean("readTransactionTemplate")
    public TransactionTemplate readTransactionTemplate(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return template;
    }
}
