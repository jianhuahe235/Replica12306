/*
 * 规格依据：spec/04-order-spec.md ORD-004、INV-007（支付成功即出票；票面不含座位号）；
 * spec/09-api-and-web-spec.md §3.6（票对象字段，不含证件号）。
 */
package com.replica12306.model;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record TicketView(
        String ticketNo,
        OffsetDateTime issuedAt,
        String trainNo,
        LocalDate runDate,
        String seatClass,
        String fromStation,
        String toStation,
        OffsetDateTime departureAt,
        OffsetDateTime arrivalAt,
        String passengerName,
        int unitPrice,
        int amount
) {
}
