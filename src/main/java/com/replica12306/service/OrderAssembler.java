/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-004、ORD-007、FARE-002（订单/票包含快照金额与行程）
 * - spec/02-query-spec.md QRY-007（时刻、历时字段来源）
 * - spec/09-api-and-web-spec.md §3.6（订单对象与票对象；无座位号、证件号）
 */
package com.replica12306.service;

import com.replica12306.model.OrderDetailsRow;
import com.replica12306.model.OrderView;
import com.replica12306.model.TicketView;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

@Component
public class OrderAssembler {

    private final TimeService timeService;

    public OrderAssembler(TimeService timeService) {
        this.timeService = timeService;
    }

    public OrderView toView(OrderDetailsRow row) {
        LocalDateTime departure = row.runDate().atStartOfDay().plusMinutes(row.departMinute());
        LocalDateTime arrival = row.runDate().atStartOfDay().plusMinutes(row.arriveMinute());
        OffsetDateTime departureAt = timeService.offset(departure);
        OffsetDateTime arrivalAt = timeService.offset(arrival);

        TicketView ticket = null;
        if (row.ticketNo() != null) {
            ticket = new TicketView(
                    row.ticketNo(),
                    timeService.offset(row.ticketIssuedAt()),
                    row.trainNo(),
                    row.runDate(),
                    row.seatClass(),
                    row.fromStation(),
                    row.toStation(),
                    departureAt,
                    arrivalAt,
                    row.passengerName(),
                    row.unitPrice(),
                    row.amount()
            );
        }

        return new OrderView(
                row.id(),
                row.status(),
                row.trainNo(),
                row.runDate(),
                row.seatClass(),
                row.fromStation(),
                row.toStation(),
                departureAt,
                arrivalAt,
                row.passengerName(),
                row.unitPrice(),
                row.amount(),
                timeService.offset(row.createdAt()),
                timeService.offset(row.expiresAt()),
                ticket
        );
    }
}
