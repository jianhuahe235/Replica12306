/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §2.4（席别、定员）
 * - spec/03-inventory-spec.md INV-001（同一席别在所有相邻区间的定员相同）
 * - spec/09-api-and-web-spec.md §3.1（席别按稳定顺序展示）
 */
package com.replica12306.mapper;

import com.replica12306.model.SeatClassRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SeatClassMapper {

    @Select("""
            SELECT train_id AS trainId, seat_class AS seatClass, capacity,
                   display_order AS displayOrder
            FROM train_seat_classes
            WHERE train_id = #{trainId}
            ORDER BY display_order, seat_class
            """)
    List<SeatClassRow> findByTrainId(@Param("trainId") long trainId);
}
