/*
 * 规格依据：
 * - spec/04-order-spec.md §9 IDM-004（同键同内容重放原响应，同键不同内容冲突）
 * - spec/10-concurrency-and-test-design.md §2.3、§4
 *   （唯一约束串行化同键请求；成功与失败等确定性响应都保留 24 小时）
 */
package com.replica12306.mapper;

import com.replica12306.model.IdempotencyRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface IdempotencyMapper {

    @Delete("""
            DELETE FROM idempotency_records
            WHERE user_id = #{userId} AND operation = #{operation}
              AND idempotency_key = #{idempotencyKey} AND expires_at <= #{now}
            """)
    int deleteExpired(@Param("userId") long userId,
                      @Param("operation") String operation,
                      @Param("idempotencyKey") String idempotencyKey,
                      @Param("now") LocalDateTime now);

    @Insert("""
            INSERT INTO idempotency_records
                (user_id, operation, idempotency_key, request_fingerprint, created_at, expires_at)
            VALUES (#{userId}, #{operation}, #{idempotencyKey}, #{requestFingerprint}, #{createdAt}, #{expiresAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(IdempotencyRecord record);

    @Update("""
            UPDATE idempotency_records
            SET http_status = #{httpStatus}, response_body = #{responseBody}, order_id = #{orderId}
            WHERE id = #{id}
            """)
    int updateResult(@Param("id") Long id,
                     @Param("httpStatus") Integer httpStatus,
                     @Param("responseBody") String responseBody,
                     @Param("orderId") String orderId);

    @Select("""
            SELECT id, user_id, operation, idempotency_key, request_fingerprint,
                   http_status, response_body, order_id, created_at, expires_at
            FROM idempotency_records
            WHERE user_id = #{userId} AND operation = #{operation}
              AND idempotency_key = #{idempotencyKey}
            """)
    IdempotencyRecord find(@Param("userId") long userId,
                           @Param("operation") String operation,
                           @Param("idempotencyKey") String idempotencyKey);
}
