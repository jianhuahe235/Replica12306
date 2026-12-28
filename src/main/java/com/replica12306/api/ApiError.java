/*
 * 规格依据：spec/09-api-and-web-spec.md §4（统一错误体 code/message/details?；details 可省略）。
 */
package com.replica12306.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String code, String message, Map<String, Object> details) {

    public ApiError(String code, String message) {
        this(code, message, null);
    }
}
