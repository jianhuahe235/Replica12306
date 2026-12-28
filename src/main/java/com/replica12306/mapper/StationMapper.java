/*
 * 规格依据：spec/02-query-spec.md QRY-009（未知车站属于参数校验错误，不能伪装成空列表）。
 */
package com.replica12306.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface StationMapper {

    @Select("SELECT COUNT(*) FROM stations WHERE code = #{code}")
    int countByCode(@Param("code") String code);
}
