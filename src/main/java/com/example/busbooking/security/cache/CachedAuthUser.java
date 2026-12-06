package com.example.busbooking.security.cache;

import com.example.busbooking.domain.enums.RoleName;
import com.example.busbooking.domain.enums.UserStatus;

public record CachedAuthUser(
        Long userId,
        String email,
        UserStatus status,
        boolean emailVerified,
        RoleName role
) {}
