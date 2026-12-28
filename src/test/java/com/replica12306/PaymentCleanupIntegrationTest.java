/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-004 ~ ORD-010、ORD-013、ORD-014、FARE-002、FARE-003
 * - spec/04-order-spec.md TMO-002、TMO-004、TMO-005
 * - spec/03-inventory-spec.md INV-005、INV-006（已出票不释放，取消只释放一次）
 * - spec/06-test-cases.md TC-ORD-004-*、TC-ORD-006-*、TC-ORD-009-*、TC-TMO-*、TC-IDM-002-*
 * 每个测试使用真实 MySQL 与可推进的 MutableClock，清理任务在测试中手动触发。
 */
package com.replica12306;

import com.fasterxml.jackson.databind.JsonNode;
import com.replica12306.service.OrderCleanupService;
import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("支付、出票与超时清理集成测试（真实 MySQL）")
class PaymentCleanupIntegrationTest extends IntegrationTestBase {

    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final String G1_B_TO_D = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"B","toStation":"D"}
            """;
    private static final String G1_A_TO_C_JAN2 = """
            {"trainNo":"G1","runDate":"2027-01-02","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final String G1_B_TO_D_JAN2 = """
            {"trainNo":"G1","runDate":"2027-01-02","seatClass":"二等座","fromStation":"B","toStation":"D"}
            """;
    private static final String G1_A_TO_C_JAN3 = """
            {"trainNo":"G1","runDate":"2027-01-03","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;

    @Autowired
    private OrderCleanupService cleanupService;

    @Test
    @DisplayName("TC-ORD-002-01：完整生命周期只出现 PENDING_PAYMENT、TICKETED、CANCELLED 三种状态")
    void lifecycleOnlyUsesTheThreeDeclaredStatuses() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderToTicket = createOrder("lifecycle-1", G1_A_TO_C_JAN2);
        String orderToCancel = createOrder("lifecycle-2", G1_B_TO_D_JAN2);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));
        pay(orderToTicket, "lifecycle-pay").andExpect(status().isOk());
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 31));
        cleanupService.cleanupExpiredOrders();
        String pendingOrder = createOrder("lifecycle-3", G1_A_TO_C_JAN3);

        assertEquals("TICKETED", orderStatus(orderToTicket));
        assertEquals("CANCELLED", orderStatus(orderToCancel));
        assertEquals("PENDING_PAYMENT", orderStatus(pendingOrder));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT status) FROM orders", Integer.class));
        assertEquals(1, ticketCount());
    }

    @Test
    @DisplayName("TC-ORD-004-01、TC-ORD-004-04：支付成功立即出票，库存不再变化")
    void paymentIssuesTicketAndKeepsInventoryConsumed() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 10));

        pay(orderId, "pay-success")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TICKETED"))
                .andExpect(jsonPath("$.ticket.ticketNo").isNotEmpty())
                .andExpect(jsonPath("$.ticket.issuedAt").value("2027-01-01T07:00:10+08:00"))
                .andExpect(jsonPath("$.ticket.trainNo").value("G1"))
                .andExpect(jsonPath("$.ticket.runDate").value("2027-01-01"))
                .andExpect(jsonPath("$.ticket.seatClass").value("二等座"))
                .andExpect(jsonPath("$.ticket.fromStation").value("A"))
                .andExpect(jsonPath("$.ticket.toStation").value("C"))
                .andExpect(jsonPath("$.ticket.passengerName").value("演示乘客"))
                .andExpect(jsonPath("$.ticket.unitPrice").value(90))
                .andExpect(jsonPath("$.ticket.amount").value(90));

        assertEquals("TICKETED", orderStatus(orderId));
        assertEquals(1, ticketCount());
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 1));

        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TICKETED"))
                .andExpect(jsonPath("$.ticket.ticketNo").isNotEmpty());
    }

    @Test
    @DisplayName("TC-TMO-002-02：now == expiresAt 时支付被拒绝，不出票、不改变状态")
    void paymentAtExpiryBoundaryIsRejected() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-expiry-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 30));

        pay(orderId, "pay-at-expiry")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_EXPIRED"));

        assertEquals("PENDING_PAYMENT", orderStatus(orderId));
        assertEquals(0, ticketCount());
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
    }

    @Test
    @DisplayName("TC-INV-010-01、TC-TMO-002-03、TC-ORD-004-02：到期未清理前仍占用库存、支付被拒，清理提交后释放")
    void expiryBeforeCleanupStillShowsOccupiedUntilCommit() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-cleanup-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 31));

        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));
        assertEquals(5, g1SecondClassAvailabilityAtoD());

        pay(orderId, "pay-before-cleanup")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_EXPIRED"));
        assertEquals(0, ticketCount());

        cleanupService.cleanupExpiredOrders();

        assertEquals("CANCELLED", orderStatus(orderId));
        assertEquals(6, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
        assertEquals(6, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 1));
        assertEquals(6, g1SecondClassAvailabilityAtoD());

        pay(orderId, "pay-after-cancel")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));
        assertEquals("CANCELLED", orderStatus(orderId));
        assertEquals(0, ticketCount());
    }

    @Test
    @DisplayName("TC-IDM-002-01 ~ 03：同一支付键重放返回原 200 响应，只有一张票")
    void paymentReplayReturnsOriginalSuccessAndOnlyOneTicket() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-idem-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));

        MvcResult first = pay(orderId, "pay-idem-key").andExpect(status().isOk()).andReturn();
        MvcResult replay = pay(orderId, "pay-idem-key").andExpect(status().isOk()).andReturn();

        assertEquals(
                first.getResponse().getContentAsString(StandardCharsets.UTF_8),
                replay.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(1, ticketCount());
        assertEquals("TICKETED", orderStatus(orderId));
    }

    @Test
    @DisplayName("TC-IDM-002-03、TC-ORD-006-02：用新支付键支付已出票订单被拒绝，不能改变终态")
    void newPaymentKeyCannotChangeTicketedOrder() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-newkey-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));
        pay(orderId, "pay-first-key").andExpect(status().isOk());
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 6));

        pay(orderId, "pay-second-key")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));

        assertEquals("TICKETED", orderStatus(orderId));
        assertEquals(1, ticketCount());
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
    }

    @Test
    @DisplayName("TC-IDM-004-05：支付幂等键绑定具体订单，拿去支付另一单返回冲突")
    void paymentKeyCannotBeReusedOnAnotherOrder() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String firstOrder = createOrder("pay-bind-create-1", G1_A_TO_C);
        String secondOrder = createOrder("pay-bind-create-2", G1_B_TO_D);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));
        pay(firstOrder, "pay-bound-key").andExpect(status().isOk());

        pay(secondOrder, "pay-bound-key")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        assertEquals("PENDING_PAYMENT", orderStatus(secondOrder));
        assertEquals(1, ticketCount());
    }

    @Test
    @DisplayName("TC-ORD-004-03：支付不存在的订单返回 404 ORDER_NOT_FOUND")
    void payingUnknownOrderReturnsNotFound() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));

        pay("not-an-order", "pay-missing-order")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        assertEquals(0, ticketCount());
    }

    @Test
    @DisplayName("TC-IDM-004-02、TC-FARE-003-02：支付缺键 400；支付带金额字段 400 且不被采用")
    void paymentWithoutKeyAndWithClientAmountIsRejected() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("pay-invalid-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));

        mockMvc.perform(post("/api/orders/{id}/pay", orderId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));

        mockMvc.perform(post("/api/orders/{id}/pay", orderId)
                        .header("Idempotency-Key", "pay-with-amount")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertEquals("PENDING_PAYMENT", orderStatus(orderId));
        assertEquals(0, ticketCount());

        pay(orderId, "pay-clean-after-validation").andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(jsonPath("$.amount").value(90))
                .andExpect(jsonPath("$.ticket.amount").value(90));
    }

    @Test
    @DisplayName("TC-INV-006-04、TC-ORD-006-01：已出票订单超过到期时间后清理不释放库存")
    void cleanupNeverReleasesTicketedOrder() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("ticketed-cleanup-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));
        pay(orderId, "ticketed-cleanup-pay").andExpect(status().isOk());
        clock.set(LocalDateTime.of(2027, 1, 1, 8, 0, 0));

        cleanupService.cleanupExpiredOrders();
        cleanupService.cleanupExpiredOrders();

        assertEquals("TICKETED", orderStatus(orderId));
        assertEquals(1, ticketCount());
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
        assertEquals(5, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 1));
    }

    @Test
    @DisplayName("TC-INV-006-01、TC-IDM-003-01、TC-ORD-009-01：到期清理取消订单，重复清理只释放一次")
    void cleanupCancelsOnceAndReleasesInventoryOnce() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("cleanup-once-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 31));

        cleanupService.cleanupExpiredOrders();
        cleanupService.cleanupExpiredOrders();
        cleanupService.cleanupExpiredOrders();

        assertEquals("CANCELLED", orderStatus(orderId));
        assertEquals(6, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 0));
        assertEquals(6, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 1));
        assertEquals(6, stock("G1", "二等座", java.time.LocalDate.of(2027, 1, 1), 2));
        assertEquals(1, orderCount());
        assertEquals(0, ticketCount());
    }

    @Test
    @DisplayName("TC-ORD-016-01：票面包含固定演示乘车人姓名，没有证件号或座位号字段")
    void ticketContainsPresetPassengerAndNoIdentityOrSeatFields() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String orderId = createOrder("ticket-fields-create", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));

        MvcResult result = pay(orderId, "ticket-fields-pay").andExpect(status().isOk()).andReturn();
        JsonNode ticket = objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("ticket");
        assertEquals("演示乘客", ticket.get("passengerName").asText());
        assertEquals(false, ticket.has("idNumber"));
        assertEquals(false, ticket.has("seatNo"));
        assertEquals(false, ticket.has("carriage"));
    }

    private String createOrder(String key, String body) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("id").asText();
    }

    private ResultActions pay(String orderId, String key) throws Exception {
        return mockMvc.perform(post("/api/orders/{id}/pay", orderId)
                .header("Idempotency-Key", key));
    }

    private String orderStatus(String orderId) {
        return jdbcTemplate.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
    }

    private int g1SecondClassAvailabilityAtoD() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "D")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return root.get(0).get("seatClasses").get(0).get("availability").asInt();
    }
}
