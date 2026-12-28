/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §4（统一错误体、HTTP 状态码与稳定错误码）
 * - spec/10-concurrency-and-test-design.md §4（保存/重放完整 HTTP 状态与响应体）
 */
package com.replica12306.service;

public record ServiceResult(int status, String body, String orderId, String location) {
}
