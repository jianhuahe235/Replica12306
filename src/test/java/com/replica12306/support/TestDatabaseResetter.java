/*
 * 规格依据：
 * - spec/05-test-strategy.md TST-005（每个用例独立、可重复，前后清理）
 * - spec/10-concurrency-and-test-design.md §7.1（SQL 脚本初始化种子，测试按外键安全顺序清理）
 * 每次清理后重新执行 spec/01 §2.4 的基线种子，测试再在此基础上覆盖夹具。
 */
package com.replica12306.support;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.DatabasePopulatorUtils;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.util.List;

public final class TestDatabaseResetter {

    private static final List<String> TABLES_IN_DELETE_ORDER = List.of(
            "tickets",
            "orders",
            "idempotency_records",
            "segment_inventory",
            "train_runs",
            "fares",
            "train_seat_classes",
            "train_stops",
            "passengers",
            "users",
            "trains",
            "stations"
    );

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public TestDatabaseResetter(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    public void reset() {
        for (String table : TABLES_IN_DELETE_ORDER) {
            jdbcTemplate.execute("DELETE FROM " + table);
        }
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                new ClassPathResource("db/seed.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        DatabasePopulatorUtils.execute(populator, dataSource);
    }
}

