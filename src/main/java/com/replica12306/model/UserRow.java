/*
 * 规格依据：spec/04-order-spec.md ORD-012（预置演示用户；首版不做登录）。
 */
package com.replica12306.model;

public record UserRow(long id, String username) {
}
