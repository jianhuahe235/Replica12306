/*
 * 规格依据：spec/01-scope-and-domain.md §2.4（席别与定员）；spec/03-inventory-spec.md INV-001。
 */
package com.replica12306.model;

public record SeatClassRow(long trainId, String seatClass, int capacity, int displayOrder) {
}
