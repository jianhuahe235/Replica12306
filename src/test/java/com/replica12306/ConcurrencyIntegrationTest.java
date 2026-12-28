/*
 * 规格依据：
 * - spec/03-inventory-spec.md INV-004、INV-005、INV-008、INV-009（库存不变量与并发安全）
 * - spec/04-order-spec.md ORD-010、IDM-001 ~ IDM-003（同键幂等、支付/清理互斥、清理幂等）
 * - spec/06-test-cases.md TC-INV-009-*、TC-IDM-001-02、TC-IDM-002-02、TC-IDM-003-02
 * - spec/10-concurrency-and-test-design.md §3 ~ §5、§8（真实 MySQL、独立连接、独立事务、整事务重试）
 * 多线程测试每个线程通过服务调用启动自己的数据库事务并等待栅栏后同时开始。
 */
package com.replica12306;

import com.fasterxml.jackson.databind.JsonNode;
import com.replica12306.service.OrderCleanupService;
import com.replica12306.service.OrderService;
import com.replica12306.service.ServiceResult;
import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("并发与幂等集成测试（真实 MySQL）")
class ConcurrencyIntegrationTest extends IntegrationTestBase {

    private static final String G1_A_TO_C = """
            {"trainNo":"G1","runDate":"2027-01-01","seatClass":"二等座","fromStation":"A","toStation":"C"}
            """;
    private static final LocalDate RUN_DATE = LocalDate.of(2027, 1, 1);

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderCleanupService cleanupService;

    @Test
    @DisplayName("TC-ORD-010-01：支付（到期前视角）与超时清理（到期后视角）并发，只有一个终态且库存一致")
    void paymentAndCleanupRaceLeavesOneConsistentOutcome() throws Exception {
        int rounds = 15;
        LocalDate baseRunDate = LocalDate.of(2027, 3, 1);
        for (int round = 0; round < rounds; round++) {
            final int roundNo = round;
            clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
            LocalDate runDate = baseRunDate.plusDays(round);
            String body = """
                    {"trainNo":"G1","runDate":"%s","seatClass":"二等座","fromStation":"A","toStation":"C"}
                    """.formatted(runDate);
            ServiceResult created = orderService.createOrder(body, "race-create-" + roundNo);
            assertEquals(201, created.status(), "第 " + round + " 轮创建订单失败");
            String orderId = created.orderId();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Future<ServiceResult> payFuture = pool.submit(() -> {
                    // 模拟支付在 expiresAt 前 1 秒已经取得服务端时间，但 SQL 与清理竞争。
                    clock.setThreadTime(LocalDateTime.of(2027, 1, 1, 7, 0, 29));
                    try {
                        ready.countDown();
                        start.await(10, TimeUnit.SECONDS);
                        return orderService.payOrder(orderId, null, "race-pay-" + roundNo);
                    } finally {
                        clock.clearThreadTime();
                    }
                });
                Future<?> cleanupFuture = pool.submit(() -> {
                    // 模拟时钟越过 expiresAt 后清理任务扫描到同一订单。
                    clock.setThreadTime(LocalDateTime.of(2027, 1, 1, 7, 0, 30));
                    try {
                        ready.countDown();
                        start.await(10, TimeUnit.SECONDS);
                        cleanupService.cleanupExpiredOrders();
                        return null;
                    } finally {
                        clock.clearThreadTime();
                    }
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS), "竞态线程未就绪");
                start.countDown();
                ServiceResult payResult = payFuture.get(60, TimeUnit.SECONDS);
                cleanupFuture.get(60, TimeUnit.SECONDS);

                String status = jdbcTemplate.queryForObject(
                        "SELECT status FROM orders WHERE id = ?", String.class, orderId);
                if ("TICKETED".equals(status)) {
                    assertEquals(200, payResult.status(), "支付赢得状态竞争时应返回 200");
                    assertEquals(1, ticketCount(orderId), "支付赢得竞争时应恰好一张票");
                    assertEquals(5, stock("G1", "二等座", runDate, 0));
                    assertEquals(5, stock("G1", "二等座", runDate, 1));
                    assertEquals(6, stock("G1", "二等座", runDate, 2));
                } else if ("CANCELLED".equals(status)) {
                    assertEquals(409, payResult.status(), "清理赢得竞争时支付必须被拒绝");
                    String code = objectMapper.readTree(payResult.body()).path("code").asText();
                    assertTrue(code.equals("ORDER_EXPIRED") || code.equals("ORDER_NOT_PAYABLE"),
                            "支付失败码应为 ORDER_EXPIRED 或 ORDER_NOT_PAYABLE，实际为 " + code);
                    assertEquals(0, ticketCount(orderId), "取消后不能存在票");
                    assertEquals(6, stock("G1", "二等座", runDate, 0));
                    assertEquals(6, stock("G1", "二等座", runDate, 1));
                    assertEquals(6, stock("G1", "二等座", runDate, 2));
                } else {
                    throw new AssertionError("并发后不能出现第三种终态，实际状态为 " + status);
                }
            } finally {
                pool.shutdownNow();
            }
        }
        assertEquals(rounds, orderCount());
    }

    @Test
    @DisplayName("TC-IDM-001-02：8 线程同键同内容下单，只产生一张订单且响应相同")
    void concurrentSameKeyCreateOrderIsIdempotent() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));

        List<ServiceResult> results = runConcurrently(8, ignored -> orderService.createOrder(G1_A_TO_C, "concurrent-key"));

        List<ServiceResult> successes = results.stream().filter(result -> result.status() == 201).toList();
        assertEquals(8, successes.size(), "同一幂等键的并发请求都应重放同一成功响应");
        String body = successes.get(0).body();
        assertTrue(successes.stream().allMatch(result -> result.body().equals(body)));
        assertEquals(1, orderCount());
        assertEquals(0, ticketCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 1));
    }

    @Test
    @DisplayName("TC-INV-009-01：20 线程抢最后 1 张票，恰好一个成功且不超卖")
    void concurrentLastTicketAllowsExactlyOneSuccess() throws Exception {
        jdbcTemplate.update("UPDATE train_seat_classes SET capacity = 1 "
                + "WHERE train_id = 1 AND seat_class = '二等座'");
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));

        List<ServiceResult> results = runConcurrently(20, i ->
                orderService.createOrder(G1_A_TO_C, "last-ticket-" + i));

        long successCount = results.stream().filter(result -> result.status() == 201).count();
        assertEquals(1, successCount, "最后 1 张票只能有一个请求成功");
        for (ServiceResult result : results.stream().filter(result -> result.status() != 201).toList()) {
            assertEquals(409, result.status(), "失败请求必须是业务/并发冲突，不能产生 500");
            String code = objectMapper.readTree(result.body()).path("code").asText();
            assertTrue(code.equals("INVENTORY_INSUFFICIENT") || code.equals("CONCURRENCY_CONFLICT"),
                    "允许库存不足或重试用尽的并发冲突，实际为 " + code);
        }
        assertEquals(1, orderCount());
        assertEquals(0, ticketCount());
        assertEquals(0, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(0, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(1, stock("G1", "二等座", RUN_DATE, 2));
    }

    @Test
    @DisplayName("TC-IDM-002-02、TC-ORD-010 相关：8 线程同键支付只出一次票")
    void concurrentSameKeyPayIssuesOneTicket() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        ServiceResult created = orderService.createOrder(G1_A_TO_C, "concurrent-pay-create");
        assertEquals(201, created.status());
        String orderId = created.orderId();
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 5));

        List<ServiceResult> results = runConcurrently(8, ignored ->
                orderService.payOrder(orderId, null, "concurrent-pay-key"));

        assertEquals(8, results.stream().filter(result -> result.status() == 200).count());
        String body = results.get(0).body();
        assertTrue(results.stream().allMatch(result -> result.body().equals(body)));
        assertEquals(1, ticketCount());
        assertEquals(5, stock("G1", "二等座", RUN_DATE, 0));
    }

    @Test
    @DisplayName("TC-IDM-003-02：8 线程并发清理同一到期订单，库存只恢复一次")
    void concurrentCleanupReleasesInventoryExactlyOnce() throws Exception {
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 0));
        ServiceResult created = orderService.createOrder(G1_A_TO_C, "cleanup-race-create");
        assertEquals(201, created.status());
        clock.set(LocalDateTime.of(2027, 1, 1, 7, 0, 31));

        runConcurrently(8, ignored -> {
            cleanupService.cleanupExpiredOrders();
            return new ServiceResult(200, "{}", null, null);
        });

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM orders WHERE id = ?", String.class, created.orderId());
        assertEquals("CANCELLED", status);
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 0));
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 1));
        assertEquals(6, stock("G1", "二等座", RUN_DATE, 2));
        assertEquals(1, orderCount());
        assertEquals(0, ticketCount());
    }

    private List<ServiceResult> runConcurrently(int threads,
                                                java.util.function.IntFunction<ServiceResult> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ServiceResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return action.apply(index);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "线程未在超时前就绪");
            start.countDown();
            List<ServiceResult> results = new ArrayList<>();
            for (Future<ServiceResult> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private int ticketCount(String orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tickets WHERE order_id = ?", Integer.class, orderId);
        return count == null ? 0 : count;
    }
}
