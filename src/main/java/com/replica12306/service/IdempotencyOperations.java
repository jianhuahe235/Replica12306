/*
 * 规格依据：spec/04-order-spec.md IDM-004（幂等作用域为演示用户+接口操作）。
 */
package com.replica12306.service;

public final class IdempotencyOperations {

    public static final String CREATE_ORDER = "CREATE_ORDER";
    public static final String PAY_ORDER = "PAY_ORDER";

    private IdempotencyOperations() {
    }
}
