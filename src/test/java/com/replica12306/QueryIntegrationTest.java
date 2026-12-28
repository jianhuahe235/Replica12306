/*
 * 规格依据：
 * - spec/02-query-spec.md QRY-001 ~ QRY-010（查询条件、跨日、经停站、空结果、非法参数）
 * - spec/04-order-spec.md FARE-004（缺价席别不发售、查询不返回该席别）
 * - spec/06-test-cases.md §1 查询用例（TC-QRY-*）
 * 测试使用真实 MySQL 8 和独立重置的种子数据（spec/05-test-strategy.md TST-002、TST-005）。
 */
package com.replica12306;

import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("查询集成测试（真实 MySQL）")
class QueryIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("TC-QRY-004-01、TC-QRY-007-01、TC-FARE-001-01、TC-INV-001-01：G1 A→D 的余票、票价、时刻与席别")
    void queryG1ReturnsFieldsAndAvailability() throws Exception {
        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "D")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].trainNo").value("G1"))
                .andExpect(jsonPath("$[0].runDate").value("2027-01-01"))
                .andExpect(jsonPath("$[0].durationMinutes").value(180))
                .andExpect(jsonPath("$[0].seatClasses[0].seatClass").value("二等座"))
                .andExpect(jsonPath("$[0].seatClasses[0].availability").value(6))
                .andExpect(jsonPath("$[0].seatClasses[0].unitPrice").value(130))
                .andExpect(jsonPath("$[0].seatClasses[1].seatClass").value("一等座"))
                .andExpect(jsonPath("$[0].seatClasses[1].availability").value(2))
                .andExpect(jsonPath("$[0].seatClasses[1].unitPrice").value(210));

        Integer inventoryRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM segment_inventory", Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(6, inventoryRows,
                "G1 两个席别各 3 个区间，查询只应初始化库存，不应扣减");
        Integer wrongInventory = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM segment_inventory
                WHERE remaining <> capacity OR version <> 0
                   OR (seat_class = '二等座' AND capacity <> 6)
                   OR (seat_class = '一等座' AND capacity <> 2)
                """,
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(0, wrongInventory,
                "查询懒创建的初始库存应为定员、满余量、版本号 0");
    }

    @Test
    @DisplayName("TC-QRY-001-01、TC-QRY-007-01：A→C 返回全部匹配车次，并按发车时刻升序")
    void queryReturnsAllMatchingTrainsSortedByDeparture() throws Exception {
        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "C")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].trainNo").value("G1"))
                .andExpect(jsonPath("$[1].trainNo").value("D999"));
    }

    @Test
    @DisplayName("TC-QRY-003-01 ~ 03：D999 跨日查询按上车站实际发车日期命中")
    void crossDayQueryUsesBoardingStationDate() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 0, 0, 0));

        mockMvc.perform(get("/api/trains")
                        .param("from", "B")
                        .param("to", "C")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].trainNo").value("D999"))
                .andExpect(jsonPath("$[0].runDate").value("2026-12-31"))
                .andExpect(jsonPath("$[0].departureAt").value("2027-01-01T01:15:00+08:00"))
                .andExpect(jsonPath("$[0].arrivalAt").value("2027-01-01T07:00:00+08:00"))
                .andExpect(jsonPath("$[0].durationMinutes").value(345));

        mockMvc.perform(get("/api/trains")
                        .param("from", "B")
                        .param("to", "C")
                        .param("date", "2027-01-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].trainNo").value("D999"))
                .andExpect(jsonPath("$[0].runDate").value("2027-01-01"))
                .andExpect(jsonPath("$[0].departureAt").value("2027-01-02T01:15:00+08:00"))
                .andExpect(jsonPath("$[0].arrivalAt").value("2027-01-02T07:00:00+08:00"));
    }

    @Test
    @DisplayName("TC-QRY-010-01：查询日期早于服务端当天返回空列表")
    void historicalDateReturnsEmptyList() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 2, 10, 0, 0));

        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "C")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        Integer runCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(0, runCount,
                "历史日期查询应在创建运行实例之前直接返回空列表");
    }

    @Test
    @DisplayName("TC-QRY-008-01、TC-QRY-009-01：合法无结果为 []，非法参数为 400")
    void emptyResultIsNotAnErrorButInvalidParametersAre() throws Exception {
        mockMvc.perform(get("/api/trains")
                        .param("from", "D")
                        .param("to", "B")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "A")
                        .param("date", "2027-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/trains")
                        .param("from", "Z")
                        .param("to", "C")
                        .param("date", "2027-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "C")
                        .param("date", "2027-13-40"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("TC-FARE-004-01：缺价席别不返回，但在该车次仍保留可售的其他席别")
    void missingFareOmitsOnlyThatSeatClass() throws Exception {
        jdbcTemplate.update("DELETE FROM fares WHERE train_id = 1 AND seat_class = '二等座' "
                + "AND from_stop_seq = 0 AND to_stop_seq = 3");

        mockMvc.perform(get("/api/trains")
                        .param("from", "A")
                        .param("to", "D")
                        .param("date", "2027-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].trainNo").value("G1"))
                .andExpect(jsonPath("$[0].seatClasses", hasSize(1)))
                .andExpect(jsonPath("$[0].seatClasses[0].seatClass").value("一等座"));
    }

    @Test
    @DisplayName("TC-QRY-005-02：无写业务操作时重复查询不扣减、不预占库存")
    void repeatedQueriesDoNotChangeInventory() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/trains")
                            .param("from", "A")
                            .param("to", "D")
                            .param("date", "2027-01-01"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].seatClasses[0].availability").value(6));
        }
        Integer nonInitial = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM segment_inventory WHERE seat_class = '二等座' AND remaining <> 6",
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(0, nonInitial);
    }
}
