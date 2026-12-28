/*
 * 规格依据：
 * - spec/02-query-spec.md QRY-002、QRY-003（任意经停站、按上车站日期查询、跨日偏移）
 * - spec/04-order-spec.md ORD-015（下单时间按上车站发车时刻判断）
 */
package com.replica12306.mapper;

import com.replica12306.model.TrainStopRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TrainStopMapper {

    @Select("""
            SELECT train_id AS trainId, stop_seq AS stopSeq, station_code AS stationCode,
                   arrive_minute AS arriveMinute, depart_minute AS departMinute
            FROM train_stops
            WHERE train_id = #{trainId}
            ORDER BY stop_seq
            """)
    List<TrainStopRow> findByTrainId(@Param("trainId") long trainId);
}
