/*
 * 规格依据：spec/09-api-and-web-spec.md §3.2（下单仅需车次、运行日、席别、上下车站）；
 * spec/04-order-spec.md ORD-016（请求不包含乘车人姓名或证件号）。
 */
package com.replica12306.model;

import java.time.LocalDate;

public record CreateOrderRequest(
        String trainNo,
        LocalDate runDate,
        String seatClass,
        String fromStation,
        String toStation
) {
}
