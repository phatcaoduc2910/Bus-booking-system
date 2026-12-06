package com.example.busbooking.business.port.repository;

import com.example.busbooking.domain.enums.RoleName;
import com.example.busbooking.domain.enums.UserStatus;
import com.example.busbooking.domain.model.User;

public interface RoleManagementRepository {
    User changeRole(Long actorId, Long targetId, RoleName role);
    void changeStatus(Long actorId, Long targetId, UserStatus status);
}
