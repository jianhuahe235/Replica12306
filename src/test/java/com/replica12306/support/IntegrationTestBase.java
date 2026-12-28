/*
 * 规格依据：
 * - spec/05-test-strategy.md §2、§7（真实 MySQL + Spring Boot Test + MockMvc，测试状态独立）
 * - spec/10-concurrency-and-test-design.md §7.1（replica12306_test 测试库）
 * 所有集成测试继承本类：每个用例开始前重置时钟和种子数据，保证可重复。
 */
package com.replica12306.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.List;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.context.annotation.Import(TestClockConfig.class)
public abstract class IntegrationTestBase {

    @Autowired
    protected MutableClock clock;
    @Autowired
    protected DataSource dataSource;
    @Autowired
    protected JdbcTemplate jdbcTemplate;
    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected ObjectMapper objectMapper;

    private TestDatabaseResetter resetter;

    @BeforeEach
    void resetDatabaseAndClock() {
        if (resetter == null) {
            resetter = new TestDatabaseResetter(dataSource, jdbcTemplate);
        }
        clock.set(TestClockConfig.DEFAULT_T0);
        resetter.reset();
    }

    /**
     * 测试断言辅助：查询指定运行日某个相邻区间的已提交余量（INV-001、INV-005）。
     * 无该库存行时返回 null，用于验证被拒绝请求没有产生副作用。
     */
    protected Integer stock(String trainNo, String seatClass, LocalDate runDate, int segmentIndex) {
        List<Integer> values = jdbcTemplate.queryForList("""
                SELECT si.remaining
                FROM segment_inventory si
                JOIN train_runs r ON r.id = si.run_id
                JOIN trains t ON t.id = r.train_id
                WHERE t.train_no = ? AND r.run_date = ? AND si.seat_class = ?
                  AND si.segment_index = ?
                """, Integer.class, trainNo, runDate, seatClass, segmentIndex);
        return values.isEmpty() ? null : values.get(0);
    }

    /**
     * 测试断言辅助：订单总数与票总数（ORD-001、ORD-004、ORD-013）。
     */
    protected int orderCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);
        return count == null ? 0 : count;
    }

    protected int ticketCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tickets", Integer.class);
        return count == null ? 0 : count;
    }
}
