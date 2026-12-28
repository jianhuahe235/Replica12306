/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §2.4（G1、D999 每日开行）
 * - spec/02-query-spec.md QRY-001、QRY-002（按车次经停站筛选）
 * - spec/09-api-and-web-spec.md §3.1（查询只对有效车次返回结果）
 */
package com.replica12306.mapper;

import com.replica12306.model.TrainRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TrainMapper {

    @Select("SELECT id, train_no AS trainNo FROM trains WHERE active = 1 ORDER BY train_no")
    List<TrainRow> findAllActive();

    @Select("SELECT id, train_no AS trainNo FROM trains WHERE train_no = #{trainNo} AND active = 1")
    TrainRow findByTrainNo(@Param("trainNo") String trainNo);

    @Select("SELECT id, train_no AS trainNo FROM trains WHERE id = #{trainId}")
    TrainRow findById(@Param("trainId") long trainId);
}
