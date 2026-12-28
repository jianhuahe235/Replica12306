/*
 * 规格依据：spec/04-order-spec.md §2、§3（订单与价格快照）；
 * spec/09-api-and-web-spec.md §3.2、§3.4、§3.6（订单响应字段和三种状态）。
 */
package com.replica12306.model;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record OrderView(
        String id,
        String status,
        String trainNo,
        LocalDate runDate,
        String seatClass,
        String fromStation,
        String toStation,
        OffsetDateTime departureAt,
        OffsetDateTime arrivalAt,
        String passengerName,
        int unitPrice,
        int amount,
        OffsetDateTime createdAt,
        OffsetDateTime expiresAt,
        TicketView ticket
) {
}
