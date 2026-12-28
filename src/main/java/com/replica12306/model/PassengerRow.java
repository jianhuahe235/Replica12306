/*
 * 规格依据：spec/04-order-spec.md ORD-016（固定预置演示乘车人，不做实名核验与实名限购）。
 */
package com.replica12306.model;

public record PassengerRow(long id, long userId, String name) {
}
