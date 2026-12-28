/*
 * 规格依据：
 * - spec/04-order-spec.md TMO-003、TMO-004（默认 TTL 可配置；后台每秒扫描，到期后最多 5 秒内释放）
 * - spec/04-order-spec.md ORD-009（待支付订单到期自动取消）
 * - spec/06-test-cases.md TC-TMO-004-01
 * - spec/10-concurrency-and-test-design.md §6、§7（后台调度配置；真实调度延迟测试用短 TTL）
 * 本类故意不注入 MutableClock：它需要一个真实运行的后台调度器和真实的 2 秒 TTL。
 * 测试数据库仍是 replica12306_test；测试前后重置种子，避免依赖其它测试类。
 */
package com.replica12306;

import com.fasterxml.jackson.databind.JsonNode;
import com.replica12306.support.TestDatabaseResetter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.cleanup.enabled=true",
        "app.order.ttl=2s",
        "app.order.cleanup-interval=1s"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("真实调度器超时清理集成测试")
class SchedulerCleanupIntegrationTest {

    private final MockMvc mockMvc;
    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    SchedulerCleanupIntegrationTest(MockMvc mockMvc, DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.mockMvc = mockMvc;
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    private TestDatabaseResetter resetter;

    @BeforeEach
    void resetDatabase() {
        if (resetter == null) {
            resetter = new TestDatabaseResetter(dataSource, jdbcTemplate);
        }
        resetter.reset();
    }

    @Test
    @DisplayName("TC-TMO-004-01：2 秒 TTL 的订单由真实后台调度器在到期后 5 秒内取消并释放库存")
    void schedulerReleasesExpiredOrderWithinFiveSeconds() throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate runDate = LocalDate.now(zone).plusDays(7);
        String body = """
                {"trainNo":"G1","runDate":"%s","seatClass":"二等座","fromStation":"A","toStation":"C"}
                """.formatted(runDate);

        MvcResult created = mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "scheduler-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode order = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                created.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String orderId = order.path("id").asText();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9);
        String status = null;
        boolean released = false;
        while (System.nanoTime() < deadline) {
            status = jdbcTemplate.queryForObject(
                    "SELECT status FROM orders WHERE id = ?", String.class, orderId);
            if ("CANCELLED".equals(status)) {
                released = true;
                break;
            }
            Thread.sleep(100);
        }

        assertTrue(released, "后台调度器应在 2 秒 TTL 到期后及时把订单取消，实际状态为 " + status);
        Long microsecondsAfterExpiry = jdbcTemplate.queryForObject("""
                SELECT TIMESTAMPDIFF(MICROSECOND, expires_at,
                       CASE WHEN status = 'CANCELLED' THEN NOW(6) ELSE expires_at END)
                FROM orders WHERE id = ?
                """, Long.class, orderId);
        // 取消后的行没有保存取消时间，使用当前数据库时间与 expires_at 的差值近似测量“到期后多久已完成”。
        assertTrue(microsecondsAfterExpiry != null && microsecondsAfterExpiry <= TimeUnit.SECONDS.toMicros(5),
                "取消应发生在 expiresAt 后最多 5 秒内，实际差值(微秒)=" + microsecondsAfterExpiry);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT MIN(si.remaining) FROM segment_inventory si "
                        + "JOIN train_runs r ON r.id = si.run_id "
                        + "WHERE r.run_date = ? AND si.seat_class = '二等座'",
                Integer.class, runDate);
        assertEquals(6, remaining);
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tickets", Integer.class));
    }
}
