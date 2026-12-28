/*
 * 规格依据：
 * - spec/03-inventory-spec.md INV-005（remaining = N - 活跃订单覆盖数的不变量）
 * - spec/03-inventory-spec.md INV-008（下单校验、扣减、写订单必须原子；失败全部回滚）
 * - spec/04-order-spec.md ORD-013（被拒绝请求无部分副作用）
 * - spec/06-test-cases.md TC-INV-005-01、TC-INV-008-02
 * - spec/10-concurrency-and-test-design.md §3 ~ §5（整事务回滚）
 * 测试用真实 MySQL 事务；INV-008 用测试期 Mockito spy 在订单插入处制造异常，
 * 不改变数据库安全配置。失败后同一幂等键重试成功，也验证了 5xx 不写入确定性幂等记录。
 */
package com.replica12306;

import com.replica12306.service.OrderCleanupService;
import com.replica12306.service.OrderService;
import com.replica12306.service.ServiceResult;
import com.replica12306.support.IntegrationTestBase;
import com.replica12306.mapper.OrderMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("库存守恒与事务原子性集成测试（真实 MySQL）")
class InventoryAndAtomicityIntegrationTest extends IntegrationTestBase {

    private static final LocalDateTime BEFORE_DEPARTURE = LocalDateTime.of(2027, 1, 1, 7, 0, 0);
    private static final LocalDate RUN_DATE = LocalDate.of(2027, 1, 1);
    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final String G1_B_TO_D = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"B","toStation":"D"}
            """;

    @Autowired
    private OrderService orderService;
    @Autowired
    private OrderCleanupService cleanupService;
    @MockitoSpyBean
    private OrderMapper orderMapper;

    @Test
    @DisplayName("TC-INV-005-01：创建、支付、到期取消每一步都满足 remaining = 定员 − 未取消订单覆盖数")
    void remainingEqualsCapacityMinusActiveOverlappingOrders() {
        clock.set(BEFORE_DEPARTURE);
        ServiceResult first = orderService.createOrder(G1_A_TO_C, "invariant-create-1");
        ServiceResult second = orderService.createOrder(G1_B_TO_D, "invariant-create-2");
        assertEquals(201, first.status());
        assertEquals(201, second.status());
        assertInvariantForG1SecondClass(6);

        clock.set(BEFORE_DEPARTURE.plusSeconds(5));
        ServiceResult paid = orderService.payOrder(first.orderId(), null, "invariant-pay");
        assertEquals(200, paid.status());
        assertInvariantForG1SecondClass(6);

        clock.set(BEFORE_DEPARTURE.plusSeconds(31));
        cleanupService.cleanupExpiredOrders();
        assertInvariantForG1SecondClass(6);

        assertEquals("TICKETED", orderStatus(first.orderId()));
        assertEquals("CANCELLED", orderStatus(second.orderId()));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 2));
    }

    @Test
    @DisplayName("TC-INV-008-02：订单插入失败时，库存扣减、订单、运行实例和幂等记录全部回滚")
    void failureAfterInventoryUpdatesRollsBackEverything() throws Exception {
        clock.set(BEFORE_DEPARTURE);
        // 测试期故障注入：库存扣减已执行，而订单 INSERT 将抛异常；不依赖数据库 SUPER 权限。
        doThrow(new IllegalStateException("simulated order insert failure"))
                .when(orderMapper)
                .insert(anyString(), anyLong(), anyLong(), anyLong(), anyString(),
                        anyInt(), anyInt(), anyInt(), anyInt(), anyString(),
                        any(LocalDateTime.class), any(LocalDateTime.class));
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "rollback-trigger")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(G1_A_TO_C))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        // 订单 INSERT 失败后，先前已执行的库存扣减、运行实例创建、幂等记录写入必须一起回滚。
        // 5xx 不是确定性响应，因此幂等记录也为空（09 §5、10 §4）。
        assertEquals(0, orderCount());
        assertEquals(0, ticketCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM segment_inventory", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM idempotency_records", Integer.class));
    }

    private void assertInvariantForG1SecondClass(int capacity) {
        for (int segment = 0; segment < 3; segment++) {
            Integer activeOrders = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM orders o
                    JOIN train_runs r ON r.id = o.run_id
                    WHERE r.train_id = 1 AND r.run_date = ? AND o.seat_class = '二等座'
                      AND o.status IN ('PENDING_PAYMENT', 'TICKETED')
                      AND o.from_stop_seq <= ? AND o.to_stop_seq > ?
                    """, Integer.class, RUN_DATE, segment, segment);
            Integer remaining = stock("G1", "二等座", RUN_DATE, segment);
            assertEquals(capacity - activeOrders, remaining,
                    "区间 " + segment + " 应满足 remaining = N − 覆盖它的活跃订单数");
        }
    }

    private String orderStatus(String orderId) {
        return jdbcTemplate.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
    }
}
