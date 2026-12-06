package com.example.busbooking.data.adapter;

import com.example.busbooking.business.port.repository.*;
import com.example.busbooking.domain.enums.RoleName;
import com.example.busbooking.domain.enums.UserStatus;
import com.example.busbooking.domain.exception.*;
import com.example.busbooking.domain.model.User;
import com.example.busbooking.security.cache.CurrentUserCacheInvalidation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Component
public class RoleManagementRepositoryAdapter implements RoleManagementRepository {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final CurrentUserCacheInvalidation invalidation;

    public RoleManagementRepositoryAdapter(JdbcTemplate jdbc, UserRepository users,
                                           CurrentUserCacheInvalidation invalidation) {
        this.jdbc = jdbc;
        this.users = users;
        this.invalidation = invalidation;
    }

    @Override
    @Transactional
    public User changeRole(Long actorId, Long targetId, RoleName role) {
        requireSuperAdmin(actorId);
        if (role != RoleName.USER && role != RoleName.ADMIN) {
            throw new InvalidAuthInputException("role", "Only USER or ADMIN can be assigned");
        }
        Account target = lockManagedTarget(targetId);
        if (role == RoleName.ADMIN && (target.status() != UserStatus.ACTIVE || !target.verified())) {
            throw new AccountNotEligibleException();
        }
        if (target.role() != role) {
            var roleIds = jdbc.queryForList("SELECT id FROM roles WHERE name = ?", Long.class, role.name());
            if (roleIds.isEmpty()) { throw new IllegalStateException("Required managed role is missing"); }
            jdbc.update("UPDATE users SET role_id = ? WHERE id = ?", roleIds.getFirst(), targetId);
            invalidation.invalidateOnCommit(targetId);
        }
        return users.findById(targetId).orElseThrow(ResourceNotFoundException::new);
    }

    @Override
    @Transactional
    public void changeStatus(Long actorId, Long targetId, UserStatus status) {
        requireSuperAdmin(actorId);
        Account target = lockManagedTarget(targetId);
        if (target.status() == status) { return; }
        jdbc.update("UPDATE users SET status = ? WHERE id = ?", status.name(), targetId);
        invalidation.invalidateOnCommit(targetId);
    }

    private void requireSuperAdmin(Long actorId) {
        Account actor = lock(actorId).stream().findFirst().orElseThrow(InvalidCredentialsException::new);
        if (actor.status() != UserStatus.ACTIVE || !actor.verified()) { throw new InvalidCredentialsException(); }
        if (actor.role() != RoleName.SUPER_ADMIN) { throw new ForbiddenOperationException(); }
    }

    private Account lockManagedTarget(Long targetId) {
        Account target = lock(targetId).stream().findFirst().orElseThrow(ResourceNotFoundException::new);
        if (target.role() == RoleName.SUPER_ADMIN) { throw new ForbiddenOperationException(); }
        return target;
    }

    private List<Account> lock(Long id) {
        return jdbc.query("""
                SELECT u.status, u.email_verified, r.name
                FROM users u JOIN roles r ON r.id = u.role_id WHERE u.id = ? FOR UPDATE OF u
                """, (row, index) -> new Account(UserStatus.valueOf(row.getString("status")),
                row.getBoolean("email_verified"), RoleName.valueOf(row.getString("name"))), id);
    }
    private record Account(UserStatus status, boolean verified, RoleName role) { }
}
