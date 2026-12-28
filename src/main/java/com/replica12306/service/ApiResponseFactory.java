/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §4（错误模型 {code,message,details?}，错误响应不泄露堆栈）
 * - spec/10-concurrency-and-test-design.md §4（幂等记录存储可重放的 JSON 响应）
 */
package com.replica12306.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.replica12306.api.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class ApiResponseFactory {

    private final ObjectMapper objectMapper;

    public ApiResponseFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ServiceResult error(HttpStatus status, String code, String message) {
        return new ServiceResult(status.value(), json(new ApiError(code, message)), null, null);
    }

    public ServiceResult success(int status, Object body, String orderId, String location) {
        return new ServiceResult(status, json(body), orderId, location);
    }

    public String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize API response", e);
        }
    }
}
