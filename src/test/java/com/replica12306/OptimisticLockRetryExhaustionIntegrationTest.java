/*
 * 规格依据：
 * - spec/03-inventory-spec.md INV-008、INV-009（版本冲突必须回滚整个事务并有限重试）
 * - spec/10-concurrency-and-test-design.md §3、§4、§5、§9（默认 5 次总尝试；重试耗尽 409；
 *   CONCURRENCY_CONFLICT 按 IDM-004 记录并可在 24 小时内重放）
 * - spec/06-test-cases.md TC-INV-009-06（重试耗尽无副作用）
 * 故障注入点：SegmentInventoryMapper.decrement 永远返回 0（影响行数不符），其余 MySQL 操作真实执行。
 */
package com.replica12306;

import com.replica12306.mapper.SegmentInventoryMapper;
import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("乐观锁重试耗尽集成测试（真实 MySQL）")
class OptimisticLockRetryExhaustionIntegrationTest extends IntegrationTestBase {

    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;

    @MockitoSpyBean
    private SegmentInventoryMapper segmentInventoryMapper;

    @Test
    @DisplayName("TC-INV-009-06：版本冲突连续发生 5 次后返回 409 CONCURRENCY_CONFLICT，无订单/库存副作用，同键重放原失败")
    void versionConflictsExhaustRetryBudgetWithoutSideEffects() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        doReturn(0).when(segmentInventoryMapper).decrement(anyLong(), anyLong());

        MvcResult first = post("optimistic-exhaust");
        MvcResult replay = post("optimistic-exhaust");

        String body = first.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(body, replay.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(0, orderCount());
        assertEquals(0, ticketCount());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM train_runs", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM segment_inventory", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE idempotency_key = 'optimistic-exhaust' "
                        + "AND http_status = 409", Integer.class));
        verify(segmentInventoryMapper, times(5)).decrement(anyLong(), anyLong());
    }

    private MvcResult post(String key) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/orders")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(G1_A_TO_C))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENCY_CONFLICT"))
                .andReturn();
    }
}
