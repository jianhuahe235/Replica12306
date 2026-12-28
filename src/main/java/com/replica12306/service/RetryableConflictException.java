/*
 * 规格依据：spec/10-concurrency-and-test-design.md §5（版本号冲突/死锁时整事务回滚并重试）。
 */
package com.replica12306.service;

public class RetryableConflictException extends RuntimeException {

    public RetryableConflictException() {
        super("Optimistic lock or retryable transaction conflict");
    }
}
