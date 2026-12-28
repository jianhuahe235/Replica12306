/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §3.3 ~ §3.5（订单详情、订单列表、排序和无分页）
 * - spec/09-api-and-web-spec.md §3.2（JSON 请求体必须符合契约）
 * - spec/04-order-spec.md IDM-004、ORD-013（失败请求也要记录；无副作用）
 * - spec/06-test-cases.md TC-ORD-004-03、TC-ORD-012 相关、TC-IDM-004-*、TC-QRY-009-01
 */
package com.replica12306;

import com.fasterxml.jackson.databind.JsonNode;
import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("订单查询与 API 契约集成测试")
class OrderQueryAndContractIntegrationTest extends IntegrationTestBase {

    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final String G1_B_TO_D = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"B","toStation":"D"}
            """;

    @Test
    @DisplayName("TC-ORD-012-01 接口：空订单返回 []；订单列表按创建时间、id 倒序，不分页")
    void ordersListIsOrderedNewestFirst() throws Exception {
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String firstId = create("list-create-1", G1_A_TO_C);
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 10));
        String secondId = create("list-create-2", G1_B_TO_D);

        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(secondId))
                .andExpect(jsonPath("$[1].id").value(firstId))
                .andExpect(jsonPath("$[0].status").value("PENDING_PAYMENT"));
    }

    @Test
    @DisplayName("TC-ORD-004-03：查看不存在的订单返回 404 ORDER_NOT_FOUND")
    void unknownOrderDetailReturns404() throws Exception {
        mockMvc.perform(get("/api/orders/no-such-order"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    @DisplayName("TC-QRY-009-01：缺少必填查询参数返回 400 VALIDATION_ERROR")
    void missingQueryParameterReturnsValidationError() throws Exception {
        mockMvc.perform(get("/api/trains").param("from", "A").param("to", "C"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("TC-IDM-004-04：损坏的 JSON 请求也按幂等键记录 400；重放原 400，换键后可成功")
    void malformedJsonIsRecordedWithIdempotencyKey() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));

        postCreate("malformed-json", "{bad-json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertEquals(0, orderCount());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM train_runs", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE idempotency_key = 'malformed-json'",
                Integer.class));

        postCreate("malformed-json", "{bad-json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        postCreate("valid-after-malformed", G1_A_TO_C)
                .andExpect(status().isCreated());
        assertEquals(1, orderCount());
    }

    @Test
    @DisplayName("TC-IDM-004-04：24 小时保留期到期后，同一幂等键可作为新请求再次处理")
    void expiredIdempotencyRecordIsTreatedAsANewRequest() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        String tomorrowBody = """
                {"trainNo":"G1","runDate":"2027-01-02","seatClass":"二等座","fromStation":"A","toStation":"C"}
                """;
        postCreate("retention-key", tomorrowBody)
                .andExpect(status().isCreated());
        assertEquals(1, orderCount());

        clock.set(LocalDateTime.of(2027, 1, 2, 7, 0, 0));
        postCreate("retention-key", tomorrowBody)
                .andExpect(status().isCreated());

        assertEquals(2, orderCount());
        Integer consumed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders o JOIN train_runs r ON r.id = o.run_id "
                        + "WHERE r.run_date = '2027-01-02'", Integer.class);
        assertEquals(2, consumed, "满 24 小时后旧幂等记录失效，同键应作为新请求处理");
    }

    private String create(String key, String body) throws Exception {
        MvcResult result = postCreate(key, body)
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode node = objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return node.path("id").asText();
    }

    private org.springframework.test.web.servlet.ResultActions postCreate(String key, String body)
            throws Exception {
        return mockMvc.perform(post("/api/orders")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
