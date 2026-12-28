/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-005、ORD-009、ORD-010、TMO-004、TMO-005
 * - spec/03-inventory-spec.md INV-006（仅 PENDING_PAYMENT→CANCELLED 才释放库存，且只释放一次）
 * - spec/10-concurrency-and-test-design.md §3.3、§5（先条件抢占订单状态，再同事务版本化加回库存）
 */
package com.replica12306.service;

import com.replica12306.mapper.OrderMapper;
import com.replica12306.mapper.SegmentInventoryMapper;
import com.replica12306.model.OrderDetailsRow;
import com.replica12306.model.SegmentInventoryRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class OrderCleanupService {

    private static final Logger log = LoggerFactory.getLogger(OrderCleanupService.class);

    private final OrderMapper orderMapper;
    private final SegmentInventoryMapper segmentInventoryMapper;
    private final TransactionTemplate writeTransactionTemplate;
    private final TimeService timeService;
    private final RetryPolicy retryPolicy;

    public OrderCleanupService(OrderMapper orderMapper,
                               SegmentInventoryMapper segmentInventoryMapper,
                               @Qualifier("writeTransactionTemplate") TransactionTemplate writeTransactionTemplate,
                               TimeService timeService,
                               RetryPolicy retryPolicy) {
        this.orderMapper = orderMapper;
        this.segmentInventoryMapper = segmentInventoryMapper;
        this.writeTransactionTemplate = writeTransactionTemplate;
        this.timeService = timeService;
        this.retryPolicy = retryPolicy;
    }

    public void cleanupExpiredOrders() {
        LocalDateTime now = timeService.now();
        List<String> expiredOrderIds = orderMapper.findExpiredPendingIds(now);
        for (String orderId : expiredOrderIds) {
            cleanupOne(orderId);
        }
    }

    private void cleanupOne(String orderId) {
        int maxAttempts = retryPolicy.maxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                writeTransactionTemplate.executeWithoutResult(status -> {
                    LocalDateTime now = timeService.now();
                    int cancelled = orderMapper.cancelIfExpired(orderId, now);
                    if (cancelled == 0) {
                        return;
                    }
                    OrderDetailsRow order = orderMapper.findDetailsById(orderId);
                    if (order == null) {
                        throw new IllegalStateException("Expired pending order disappeared: " + orderId);
                    }
                    List<SegmentInventoryRow> segments = segmentInventoryMapper.findCovered(
                            order.runId(), order.seatClass(), order.fromStopSeq(), order.toStopSeq());
                    int expectedSegments = order.toStopSeq() - order.fromStopSeq();
                    if (segments.size() != expectedSegments) {
                        throw new IllegalStateException("Inventory segments are missing for cancelled order: " + orderId);
                    }
                    for (SegmentInventoryRow segment : segments) {
                        if (segmentInventoryMapper.increment(segment.id(), segment.version()) != 1) {
                            throw new RetryableConflictException();
                        }
                    }
                });
                return;
            } catch (RetryableConflictException | TransientDataAccessException retryable) {
                if (attempt >= maxAttempts) {
                    log.error("Giving up cleanup of order {} after {} attempts; it remains pending for the next scan",
                            orderId, attempt, retryable);
                    return;
                }
                retryPolicy.sleepBeforeNextAttempt(attempt);
            }
        }
    }
}
