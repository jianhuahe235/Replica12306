/*
 * 规格依据：
 * - spec/03-inventory-spec.md §2 INV-001 ~ INV-006（区间余量、覆盖范围、扣减、释放）
 * - spec/03-inventory-spec.md §6、spec/10-concurrency-and-test-design.md §3、§5
 *   （按固定站序做版本号条件更新；任一影响行数不符则回滚重试）
 */
package com.replica12306.mapper;

import com.replica12306.model.SegmentInventoryRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface SegmentInventoryMapper {

    @Insert("""
            INSERT IGNORE INTO segment_inventory
                (run_id, seat_class, segment_index, capacity, remaining, version)
            VALUES (#{runId}, #{seatClass}, #{segmentIndex}, #{capacity}, #{remaining}, 0)
            """)
    int insertIgnore(@Param("runId") long runId,
                     @Param("seatClass") String seatClass,
                     @Param("segmentIndex") int segmentIndex,
                     @Param("capacity") int capacity,
                     @Param("remaining") int remaining);

    @Select("""
            SELECT id, run_id AS runId, seat_class AS seatClass, segment_index AS segmentIndex,
                   capacity, remaining, version
            FROM segment_inventory
            WHERE run_id = #{runId} AND seat_class = #{seatClass}
              AND segment_index >= #{fromSeq} AND segment_index < #{toSeq}
            ORDER BY segment_index
            """)
    List<SegmentInventoryRow> findCovered(@Param("runId") long runId,
                                          @Param("seatClass") String seatClass,
                                          @Param("fromSeq") int fromSeq,
                                          @Param("toSeq") int toSeq);

    @Update("""
            UPDATE segment_inventory
            SET remaining = remaining - 1, version = version + 1
            WHERE id = #{id} AND version = #{expectedVersion} AND remaining >= 1
            """)
    int decrement(@Param("id") long id, @Param("expectedVersion") long expectedVersion);

    @Update("""
            UPDATE segment_inventory
            SET remaining = remaining + 1, version = version + 1
            WHERE id = #{id} AND version = #{expectedVersion} AND remaining < capacity
            """)
    int increment(@Param("id") long id, @Param("expectedVersion") long expectedVersion);
}
