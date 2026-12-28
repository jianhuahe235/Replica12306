/*
 * 规格依据：spec/04-order-spec.md FARE-001、FARE-002（按车次+席别+OD 配置的单价）；
 * spec/02-query-spec.md QRY-006。
 */
package com.replica12306.model;

public record FareRow(long trainId, String seatClass, int fromStopSeq, int toStopSeq, int unitPrice) {
}
