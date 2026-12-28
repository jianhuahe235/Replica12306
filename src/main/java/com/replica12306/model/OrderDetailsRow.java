/*
 * 规格依据：spec/04-order-spec.md §2（订单字段、价格快照）、§3（到达/出发）；
 * spec/09-api-and-web-spec.md §3.6（订单与票对象字段）。
 * 该行通过联表读取运行日与时刻，用 departMinute/arriveMinute 反推上、下车站时刻。
 */
package com.replica12306.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record OrderDetailsRow(
        String id,
        String status,
        String trainNo,
        LocalDate runDate,
        String seatClass,
        String fromStation,
        String toStation,
        int fromStopSeq,
        int toStopSeq,
        LocalDateTime createdAt,
        LocalDateTime expiresAt,
        String passengerName,
        int unitPrice,
        int amount,
        long runId,
        int departMinute,
        int arriveMinute,
        String ticketNo,
        LocalDateTime ticketIssuedAt
) {
}
