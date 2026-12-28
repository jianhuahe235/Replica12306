/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §2.2 SCP-007（首版所有车次每日开行）
 * - spec/02-query-spec.md QRY-003、spec/03-inventory-spec.md INV-001（运行实例与库存归属）
 * - spec/10-concurrency-and-test-design.md §3.1（保证运行实例幂等创建）
 */
package com.replica12306.mapper;

import com.replica12306.model.TrainRunRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Mapper
public interface TrainRunMapper {

    @Insert("""
            INSERT IGNORE INTO train_runs (train_id, run_date, created_at)
            VALUES (#{trainId}, #{runDate}, #{createdAt})
            """)
    int insertIgnore(@Param("trainId") long trainId,
                     @Param("runDate") LocalDate runDate,
                     @Param("createdAt") LocalDateTime createdAt);

    @Select("""
            SELECT id, train_id AS trainId, run_date AS runDate, created_at AS createdAt
            FROM train_runs
            WHERE train_id = #{trainId} AND run_date = #{runDate}
            """)
    TrainRunRow find(@Param("trainId") long trainId, @Param("runDate") LocalDate runDate);
}
