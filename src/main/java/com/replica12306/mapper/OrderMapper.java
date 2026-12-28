/*
 * 规格依据：
 * - spec/04-order-spec.md §2 ORD-002 ~ ORD-010、ORD-013（状态机、原子下单、超时取消、互斥）
 * - spec/04-order-spec.md TMO-002、TMO-004、TMO-005（到期即拒绝支付、清理释放）
 * - spec/09-api-and-web-spec.md §3.3 ~ §3.6（订单详情、列表、票对象）
 * - spec/10-concurrency-and-test-design.md §3（订单状态条件更新与库存释放同一事务）
 * 所有状态变更都通过带状态/时间条件的 UPDATE 完成，不提供无条件改状态的方法。
 */
package com.replica12306.mapper;

import com.replica12306.model.OrderDetailsRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrderMapper {

    @Insert("""
            INSERT INTO orders
                (id, user_id, passenger_id, run_id, seat_class, from_stop_seq, to_stop_seq,
                 unit_price, amount, status, created_at, expires_at)
            VALUES (#{id}, #{userId}, #{passengerId}, #{runId}, #{seatClass}, #{fromStopSeq},
                    #{toStopSeq}, #{unitPrice}, #{amount}, #{status}, #{createdAt}, #{expiresAt})
            """)
    int insert(@Param("id") String id,
               @Param("userId") long userId,
               @Param("passengerId") long passengerId,
               @Param("runId") long runId,
               @Param("seatClass") String seatClass,
               @Param("fromStopSeq") int fromStopSeq,
               @Param("toStopSeq") int toStopSeq,
               @Param("unitPrice") int unitPrice,
               @Param("amount") int amount,
               @Param("status") String status,
               @Param("createdAt") LocalDateTime createdAt,
               @Param("expiresAt") LocalDateTime expiresAt);

    @Update("""
            UPDATE orders
            SET status = 'TICKETED'
            WHERE id = #{id} AND status = 'PENDING_PAYMENT' AND expires_at > #{now}
            """)
    int markTicketedIfPayable(@Param("id") String id, @Param("now") LocalDateTime now);

    @Update("""
            UPDATE orders
            SET status = 'CANCELLED'
            WHERE id = #{id} AND status = 'PENDING_PAYMENT' AND expires_at <= #{now}
            """)
    int cancelIfExpired(@Param("id") String id, @Param("now") LocalDateTime now);

    @Select("""
            SELECT id
            FROM orders
            WHERE status = 'PENDING_PAYMENT' AND expires_at <= #{now}
            ORDER BY expires_at, id
            LIMIT 500
            """)
    List<String> findExpiredPendingIds(@Param("now") LocalDateTime now);

    String DETAIL_SELECT = """
            SELECT o.id AS id, o.status AS status, t.train_no AS trainNo, r.run_date AS runDate,
                   o.seat_class AS seatClass, fs.station_code AS fromStation, ts.station_code AS toStation,
                   o.from_stop_seq AS fromStopSeq, o.to_stop_seq AS toStopSeq,
                   o.created_at AS createdAt, o.expires_at AS expiresAt,
                   p.name AS passengerName, o.unit_price AS unitPrice, o.amount AS amount,
                   o.run_id AS runId, fs.depart_minute AS departMinute, ts.arrive_minute AS arriveMinute,
                   tk.ticket_no AS ticketNo, tk.issued_at AS ticketIssuedAt
            FROM orders o
            JOIN train_runs r ON r.id = o.run_id
            JOIN trains t ON t.id = r.train_id
            JOIN train_stops fs ON fs.train_id = r.train_id AND fs.stop_seq = o.from_stop_seq
            JOIN train_stops ts ON ts.train_id = r.train_id AND ts.stop_seq = o.to_stop_seq
            JOIN passengers p ON p.id = o.passenger_id
            LEFT JOIN tickets tk ON tk.order_id = o.id
            """;

    @Select(DETAIL_SELECT + " WHERE o.id = #{id}")
    OrderDetailsRow findDetailsById(@Param("id") String id);

    @Select(DETAIL_SELECT + " ORDER BY o.created_at DESC, o.id DESC")
    List<OrderDetailsRow> findAllDetails();
}
