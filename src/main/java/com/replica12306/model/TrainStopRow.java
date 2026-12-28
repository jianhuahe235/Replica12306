/*
 * 规格依据：spec/01-scope-and-domain.md §5 DOM-002（相对运行日的日期偏移与时刻）；
 * spec/02-query-spec.md QRY-002、QRY-003。
 */
package com.replica12306.model;

public record TrainStopRow(long trainId, int stopSeq, String stationCode,
                           Integer arriveMinute, Integer departMinute) {
}
