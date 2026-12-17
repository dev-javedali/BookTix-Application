package com.booktix.dev;

import com.booktix.identity.AccountService;
import com.booktix.security.AdminSecondFactorService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("dev")
public class DemoAdminBootstrap implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final AdminSecondFactorService secondFactorService;
    private final boolean enabled;
    private final String email;
    private final String password;
    private final String role;
    private final String totpSecret;
    private final Long branchId;

    public DemoAdminBootstrap(
        JdbcTemplate jdbcTemplate,
        PasswordEncoder passwordEncoder,
        AdminSecondFactorService secondFactorService,
        @Value("${booktix.demo-admin.enabled:false}") boolean enabled,
        @Value("${booktix.demo-admin.email:}") String email,
        @Value("${booktix.demo-admin.password:}") String password,
        @Value("${booktix.demo-admin.role:BRANCH_ADMIN}") String role,
        @Value("${booktix.demo-admin.totp-secret:}") String totpSecret,
        @Value("${booktix.demo-admin.branch-id:}") String branchId
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.secondFactorService = secondFactorService;
        this.enabled = enabled;
        this.email = email;
        this.password = password;
        this.role = role;
        this.totpSecret = totpSecret;
        this.branchId = branchId.isBlank() ? null : Long.valueOf(branchId);
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        validateConfiguration();
        String normalizedEmail = AccountService.normalizeEmail(email);
        List<Long> existing = jdbcTemplate.query("""
            SELECT account_id
            FROM account
            WHERE email_key = ?
              AND role = ?
              AND status = 'ACTIVE'
            """, (rs, rowNum) -> rs.getLong(1), normalizedEmail, role);

        long adminId;
        if (existing.isEmpty()) {
            adminId = jdbcTemplate.queryForObject("""
                INSERT INTO account (email, email_key, password_hash, role, status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                RETURNING account_id
                """, Long.class, normalizedEmail, normalizedEmail,
                passwordEncoder.encode(password), role);
            jdbcTemplate.update("""
                INSERT INTO admin (account_id, admin_type, status)
                VALUES (?, ?, 'ACTIVE')
                """, adminId, role);
        } else {
            adminId = existing.getFirst();
            Integer adminCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM admin
                WHERE account_id = ?
                  AND admin_type = ?
                  AND status = 'ACTIVE'
                """, Integer.class, adminId, role);
            if (adminCount == null || adminCount != 1) {
                throw new IllegalStateException("Existing demo account is not an active administrator");
            }
        }

        if (branchId != null) {
            Integer branchCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM cinema_branch WHERE branch_id = ? AND status = 'ACTIVE'
                """, Integer.class, branchId);
            if (branchCount == null || branchCount != 1) {
                throw new IllegalStateException("Configured demo branch does not exist or is inactive");
            }
            jdbcTemplate.update("""
                INSERT INTO admin_assignment (admin_id, branch_id, status)
                SELECT ?, ?, 'ACTIVE'
                WHERE NOT EXISTS (
                    SELECT 1 FROM admin_assignment
                    WHERE admin_id = ? AND branch_id = ? AND status = 'ACTIVE'
                )
                """, adminId, branchId, adminId, branchId);
        }

        secondFactorService.provisionAuthenticator(adminId, totpSecret);
    }

    private void validateConfiguration() {
        if (email.isBlank() || password.isBlank() || totpSecret.isBlank()) {
            throw new IllegalStateException(
                "Demo admin setup requires an email, password, and authenticator secret");
        }
        if (!List.of("BRANCH_ADMIN", "SUPER_ADMIN").contains(role)) {
            throw new IllegalStateException("Demo admin role must be BRANCH_ADMIN or SUPER_ADMIN");
        }
        if ("BRANCH_ADMIN".equals(role) && branchId == null) {
            throw new IllegalStateException("Demo Branch Admin setup requires a branch ID");
        }
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Demo admin password must be 12-72 UTF-8 bytes");
        }
    }
}
