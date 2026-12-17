package com.booktix.admin;

import com.booktix.identity.IdentityDtos.BranchInfo;
import com.booktix.security.AccountPrincipal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
public class AdminAuthorizationService {

    private final JdbcTemplate jdbcTemplate;

    public AdminAuthorizationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public BranchInfo branch(long branchId, AccountPrincipal principal) {
        if ("BRANCH_ADMIN".equals(principal.role())) {
            Integer assignmentCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM admin_assignment
                WHERE admin_id = ?
                  AND branch_id = ?
                  AND status = 'ACTIVE'
                  AND revoked_at IS NULL
                """, Integer.class, principal.accountId(), branchId);
            if (assignmentCount == null || assignmentCount != 1) {
                throw new AccessDeniedException("Branch assignment is required");
            }
        }
        return jdbcTemplate.queryForObject("""
            SELECT branch_id, name, address, status
            FROM cinema_branch
            WHERE branch_id = ?
            """, (rs, rowNum) -> new BranchInfo(
            rs.getLong("branch_id"),
            rs.getString("name"),
            rs.getString("address"),
            rs.getString("status")
        ), branchId);
    }

    public List<BranchInfo> allBranches(AccountPrincipal principal) {
        requireSuperAdmin(principal);
        return jdbcTemplate.query("""
            SELECT branch_id, name, address, status
            FROM cinema_branch
            ORDER BY name
            """, (rs, rowNum) -> new BranchInfo(
            rs.getLong("branch_id"),
            rs.getString("name"),
            rs.getString("address"),
            rs.getString("status")
        ));
    }

    public void requireSuperAdmin(AccountPrincipal principal) {
        if (!"SUPER_ADMIN".equals(principal.role())) {
            throw new AccessDeniedException("Super Admin role is required");
        }
    }
}
