/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-012（首版只有一个预置演示用户）
 * - spec/04-order-spec.md ORD-016（订单自动关联一个固定预置演示乘车人）
 */
package com.replica12306.mapper;

import com.replica12306.model.PassengerRow;
import com.replica12306.model.UserRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IdentityMapper {

    @Select("SELECT id, username FROM users ORDER BY id LIMIT 1")
    UserRow findFirstUser();

    @Select("""
            SELECT id, user_id AS userId, name
            FROM passengers
            WHERE user_id = #{userId}
            ORDER BY id
            LIMIT 1
            """)
    PassengerRow findFirstPassenger(@Param("userId") long userId);
}
