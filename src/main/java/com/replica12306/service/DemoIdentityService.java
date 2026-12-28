/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-012（预置演示用户，不做登录/权限）
 * - spec/04-order-spec.md ORD-016（固定预置演示乘车人，请求不传证件信息）
 */
package com.replica12306.service;

import com.replica12306.mapper.IdentityMapper;
import com.replica12306.model.PassengerRow;
import com.replica12306.model.UserRow;
import org.springframework.stereotype.Service;

@Service
public class DemoIdentityService {

    private final IdentityMapper identityMapper;

    public DemoIdentityService(IdentityMapper identityMapper) {
        this.identityMapper = identityMapper;
    }

    public UserRow currentUser() {
        UserRow user = identityMapper.findFirstUser();
        if (user == null) {
            throw new IllegalStateException("No preset demo user exists");
        }
        return user;
    }

    public PassengerRow currentPassenger(long userId) {
        PassengerRow passenger = identityMapper.findFirstPassenger(userId);
        if (passenger == null) {
            throw new IllegalStateException("No preset demo passenger exists for user " + userId);
        }
        return passenger;
    }
}
