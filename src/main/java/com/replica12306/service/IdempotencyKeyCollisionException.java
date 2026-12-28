/*
 * 规格依据：spec/10-concurrency-and-test-design.md §4（唯一约束串行化同键请求）。
 * 将 MyBatis 的唯一键冲突转换成幂等协调器可识别的内部信号，避免被误当业务 500。
 */
package com.replica12306.service;

public class IdempotencyKeyCollisionException extends RuntimeException {

    public IdempotencyKeyCollisionException() {
        super("Idempotency key already exists");
    }
}
