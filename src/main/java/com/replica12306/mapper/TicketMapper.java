/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-001、ORD-004（一单一票，支付成功即出票）
 * - spec/04-order-spec.md ORD-006（终态不可重复出票）
 * - spec/09-api-and-web-spec.md §3.6（票号不透明，不包含座位号或证件号）
 */
package com.replica12306.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface TicketMapper {

    @Insert("""
            INSERT INTO tickets (ticket_no, order_id, issued_at)
            VALUES (#{ticketNo}, #{orderId}, #{issuedAt})
            """)
    int insert(@Param("ticketNo") String ticketNo,
               @Param("orderId") String orderId,
               @Param("issuedAt") LocalDateTime issuedAt);
}
