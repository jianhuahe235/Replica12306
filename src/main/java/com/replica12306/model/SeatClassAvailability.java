/*
 * 规格依据：spec/02-query-spec.md QRY-004、QRY-006、QRY-007（席别名、可售张数、票价）。
 */
package com.replica12306.model;

public record SeatClassAvailability(String seatClass, int availability, int unitPrice) {
}
