/*
 * 规格依据：spec/03-inventory-spec.md INV-001、INV-005（区间余量守恒）；
 * spec/10-concurrency-and-test-design.md §2.1（capacity、remaining、version）。
 */
package com.replica12306.model;

public record SegmentInventoryRow(long id, long runId, String seatClass, int segmentIndex,
                                  int capacity, int remaining, long version) {
}
