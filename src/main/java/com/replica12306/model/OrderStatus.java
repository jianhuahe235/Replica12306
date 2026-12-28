/*
 * 规格依据：spec/04-order-spec.md §1、§2 ORD-002（只有三种订单状态与三条合法迁移）。
 */
package com.replica12306.model;

public enum OrderStatus {
    PENDING_PAYMENT,
    TICKETED,
    CANCELLED
}
