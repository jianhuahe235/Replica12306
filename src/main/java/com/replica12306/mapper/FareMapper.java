/*
 * 规格依据：
 * - spec/04-order-spec.md FARE-001 ~ FARE-004（按车次+席别+OD 的价目表；缺价不发售）
 * - spec/02-query-spec.md QRY-006（查询展示配置单价）
 */
package com.replica12306.mapper;

import com.replica12306.model.FareRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface FareMapper {

    @Select("""
            SELECT train_id AS trainId, seat_class AS seatClass, from_stop_seq AS fromStopSeq,
                   to_stop_seq AS toStopSeq, unit_price AS unitPrice
            FROM fares
            WHERE train_id = #{trainId}
            """)
    List<FareRow> findByTrainId(@Param("trainId") long trainId);

    @Select("""
            SELECT train_id AS trainId, seat_class AS seatClass, from_stop_seq AS fromStopSeq,
                   to_stop_seq AS toStopSeq, unit_price AS unitPrice
            FROM fares
            WHERE train_id = #{trainId} AND seat_class = #{seatClass}
              AND from_stop_seq = #{fromStopSeq} AND to_stop_seq = #{toStopSeq}
            """)
    FareRow find(@Param("trainId") long trainId,
                 @Param("seatClass") String seatClass,
                 @Param("fromStopSeq") int fromStopSeq,
                 @Param("toStopSeq") int toStopSeq);
}
