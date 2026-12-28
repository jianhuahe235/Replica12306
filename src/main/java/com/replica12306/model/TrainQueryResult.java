/*
 * 规格依据：spec/02-query-spec.md QRY-003、QRY-007（查询结果字段与排序依据）；
 * spec/09-api-and-web-spec.md §3.1（JSON 结构）。
 */
package com.replica12306.model;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record TrainQueryResult(
        String trainNo,
        LocalDate runDate,
        String fromStation,
        String toStation,
        OffsetDateTime departureAt,
        OffsetDateTime arrivalAt,
        long durationMinutes,
        List<SeatClassAvailability> seatClasses
) {
}
