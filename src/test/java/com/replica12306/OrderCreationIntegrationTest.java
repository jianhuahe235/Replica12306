/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-001 ~ ORD-016、FARE-001 ~ FARE-004、TMO-003、IDM-001 ~ IDM-004
 * - spec/03-inventory-spec.md INV-002 ~ INV-009（区间扣减、失败无部分副作用）
 * - spec/06-test-cases.md §3 票价、§4 订单、§6 幂等（TC-FARE-*、TC-ORD-*、TC-IDM-*）
 * 测试使用真实 MySQL 8；每个用例前重置到 spec/01 §2.4 的演示种子。
 */
package com.replica12306;

import com.fasterxml.jackson.databind.JsonNode;
import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("下单集成测试（真实 MySQL）")
class OrderCreationIntegrationTest extends IntegrationTestBase {

    private static final LocalDate RUN_DATE = LocalDate.of(2027, 1, 1);
    private static final LocalDateTime BEFORE_DEPARTURE = LocalDateTime.of(2027, 1, 1, 7, 0, 0);

    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final String G1_B_TO_D = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"B","toStation":"D"}
            """;
    private static final String G1_A_TO_D = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"D"}
            """;
    private static final String G1_WITH_PASSENGER = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C","passengerName":"张三"}
            """;

    @Test
    @DisplayName("TC-ORD-001-01、TC-ORD-003-01、TC-INV-002-01、TC-TMO-001-01、TC-TMO-003-02：下单成功、价格快照、库存原子扣减")
    void createOrderOccupiesStockAndStoresSnapshot() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        MvcResult result = postOrder("create-a-c", G1_A_TO_C)
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, startsWith("/api/orders/")))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.trainNo").value("G1"))
                .andExpect(jsonPath("$.runDate").value("2027-01-01"))
                .andExpect(jsonPath("$.seatClass").value("二等座"))
                .andExpect(jsonPath("$.fromStation").value("A"))
                .andExpect(jsonPath("$.toStation").value("C"))
                .andExpect(jsonPath("$.passengerName").value("演示乘客"))
                .andExpect(jsonPath("$.unitPrice").value(90))
                .andExpect(jsonPath("$.amount").value(90))
                .andExpect(jsonPath("$.createdAt").value("2027-01-01T07:00:00+08:00"))
                .andExpect(jsonPath("$.expiresAt").value("2027-01-01T07:00:30+08:00"))
                .andExpect(jsonPath("$.ticket").value(nullValue()))
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String orderId = body.path("id").asText();
        assertEquals("/api/orders/" + orderId, result.getResponse().getHeader(HttpHeaders.LOCATION));

        assertEquals(1, orderCount());
        assertEquals(0, ticketCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 2));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE idempotency_key = 'create-a-c' "
                        + "AND http_status = 201 AND order_id IS NOT NULL", Integer.class));
    }

    @Test
    @DisplayName("TC-ORD-017-01、TC-ORD-017-02：同一演示乘车人可重复购买同一运行实例和重叠行程")
    void samePassengerCanRepeatAndOverlapPurchases() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        postOrder("repeat-1", G1_A_TO_C).andExpect(status().isCreated());
        postOrder("repeat-2", G1_A_TO_C).andExpect(status().isCreated());
        postOrder("overlap-1", G1_B_TO_D).andExpect(status().isCreated());

        assertEquals(3, orderCount());
        Integer pendingOrders = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE status = 'PENDING_PAYMENT'", Integer.class);
        assertEquals(3, pendingOrders);
        assertEquals(0, ticketCount());
    }

    @Test
    @DisplayName("TC-IDM-001-01：同键同内容重放返回原响应，字段顺序不同但仍同一业务内容也重放")
    void replayReturnsOriginalResponseWithoutSecondEffect() throws Exception {
        clock.set(BEFORE_DEPARTURE);
        String reorderedBody = """
                { "toStation" : "C", "fromStation":"A", "seatClass":"二等座",
                  "runDate":"2027-01-01", "trainNo":"G1" }
                """;

        MvcResult first = postOrder("idem-create", G1_A_TO_C)
                .andExpect(status().isCreated())
                .andReturn();
        MvcResult replay = postOrder("idem-create", G1_A_TO_C)
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION,
                        first.getResponse().getHeader(HttpHeaders.LOCATION)))
                .andReturn();
        MvcResult reordered = postOrder("idem-create", reorderedBody)
                .andExpect(status().isCreated())
                .andReturn();

        String firstBody = first.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(firstBody, replay.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(firstBody, reordered.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(1, orderCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 1));
    }

    @Test
    @DisplayName("TC-IDM-001-03：同键不同请求内容冲突，不产生新订单或新扣减")
    void sameKeyDifferentContentConflicts() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        postOrder("idem-conflict", G1_A_TO_C).andExpect(status().isCreated());
        postOrder("idem-conflict", G1_B_TO_D)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        assertEquals(1, orderCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 2));
    }

    @Test
    @DisplayName("TC-IDM-001-04：不同键即使请求内容相同也是两个独立意图")
    void differentKeysCreateTwoIndependentOrders() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        MvcResult first = postOrder("independent-1", G1_A_TO_C).andExpect(status().isCreated()).andReturn();
        MvcResult second = postOrder("independent-2", G1_A_TO_C).andExpect(status().isCreated()).andReturn();

        JsonNode firstBody = objectMapper.readTree(
                first.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode secondBody = objectMapper.readTree(
                second.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertNotEquals(firstBody.path("id").asText(), secondBody.path("id").asText());
        assertEquals(2, orderCount());
        assertEquals(4, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(4, stock("G1", "二等座", RUN_DATE, 1));
    }

    @Test
    @DisplayName("TC-IDM-004-01：下单缺少 Idempotency-Key 返回 400，且不产生订单或幂等记录")
    void missingIdempotencyKeyIsRejected() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(G1_A_TO_C))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));

        assertEquals(0, orderCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM idempotency_records", Integer.class));
    }

    @Test
    @DisplayName("TC-IDM-004-07、TC-ORD-016-02：参数错误也记录；同键重放原 400，改内容同键冲突，换键可重试")
    void validationFailureIsRecordedAndCanOnlyBeRetriedWithNewKey() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        postOrder("invalid-create", G1_WITH_PASSENGER)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertEquals(0, orderCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class));

        postOrder("invalid-create", G1_WITH_PASSENGER)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        postOrder("invalid-create", G1_A_TO_C)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        postOrder("valid-after-invalid", G1_A_TO_C)
                .andExpect(status().isCreated());

        assertEquals(1, orderCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
    }

    @Test
    @DisplayName("TC-INV-004-02、TC-ORD-003-02：库存不足时整体失败，不产生订单、不留下部分扣减")
    void insufficientInventoryDoesNotCreateOrderOrPartiallyDecrement() throws Exception {
        jdbcTemplate.update("UPDATE train_seat_classes SET capacity = 2 "
                + "WHERE train_id = 1 AND seat_class = '二等座'");
        clock.set(BEFORE_DEPARTURE);

        postOrder("stock-1", G1_A_TO_C).andExpect(status().isCreated());
        postOrder("stock-2", G1_B_TO_D).andExpect(status().isCreated());
        postOrder("stock-3", G1_A_TO_D)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVENTORY_INSUFFICIENT"));

        assertEquals(2, orderCount());
        assertEquals(1, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(0, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(1, stock("G1", "二等座", RUN_DATE, 2));
        assertEquals(0, ticketCount());
    }

    @Test
    @DisplayName("TC-ORD-015-01：恰好到达上车站发车时刻时拒绝下单，且不初始化运行实例")
    void departureBoundaryRejectsOrder() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 8, 0, 0));

        postOrder("departed", G1_A_TO_C)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEPARTURE_PASSED"));

        assertEquals(0, orderCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class));
    }

    @Test
    @DisplayName("TC-ORD-003-02、TC-FARE-004-02：不存在的车次/席别/反向行程/缺价分别被拒绝且无副作用")
    void invalidRouteSeatTrainAndMissingFareAreRejected() throws Exception {
        clock.set(BEFORE_DEPARTURE);

        postOrder("bad-train", """
                {"trainNo":"X999","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
                """).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TRAIN_RUN_NOT_FOUND"));

        postOrder("bad-seat", """
                {"trainNo":"G1","runDate":"2027-01-01","seatClass":"商务座","fromStation":"A","toStation":"C"}
                """).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SEAT_CLASS_NOT_FOUND"));

        postOrder("bad-direction", """
                {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"C","toStation":"A"}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        jdbcTemplate.update("DELETE FROM fares WHERE train_id = 1 AND seat_class = '二等座' "
                + "AND from_stop_seq = 0 AND to_stop_seq = 2");
        postOrder("missing-fare", G1_A_TO_C)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FARE_NOT_CONFIGURED"));

        assertEquals(0, orderCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class));
    }

    @Test
    @DisplayName("TC-FARE-002-01：价目表修改后，已有订单仍返回下单时的价格快照")
    void existingOrderKeepsPriceSnapshotAfterFareChange() throws Exception {
        clock.set(BEFORE_DEPARTURE);
        MvcResult created = postOrder("snapshot", G1_A_TO_C).andExpect(status().isCreated()).andReturn();
        String orderId = objectMapper.readTree(
                created.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("id").asText();

        jdbcTemplate.update("UPDATE fares SET unit_price = 999 WHERE train_id = 1 AND seat_class = '二等座' "
                + "AND from_stop_seq = 0 AND to_stop_seq = 2");

        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unitPrice").value(90))
                .andExpect(jsonPath("$.amount").value(90));
    }

    private ResultActions postOrder(String idempotencyKey, String body) throws Exception {
        var request = post("/api/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(request);
    }
}
