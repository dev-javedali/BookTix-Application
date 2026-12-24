package com.booktix.dev;

import com.booktix.identity.AccountService;
import com.booktix.security.AdminSecondFactorService;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("dev")
public class DemoAdminBootstrap implements ApplicationRunner {

    private record AdminSeed(String email, String password, String role, String branch,
                             String displayName, String totpSecret) {}

    private static final List<String> EXPECTED_EMAILS = List.of(
        "superadmin@booktix.demo",
        "karachi.admin@booktix.demo",
        "lahore.admin@booktix.demo",
        "islamabad.admin@booktix.demo"
    );

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final AdminSecondFactorService secondFactorService;
    private final boolean enabled;
    private final String accounts;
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
        @Value("${booktix.demo-admin.accounts:}") String accounts,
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
        this.accounts = accounts;
        this.email = email;
        this.password = password;
        this.role = role;
        this.totpSecret = totpSecret;
        this.branchId = branchId.isBlank() ? null : Long.valueOf(branchId);
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled) return;
        if (!accounts.isBlank()) {
            bootstrapPortfolioAdmins(true);
            return;
        }
        bootstrapSingleAdmin();
    }

    void bootstrapPortfolioAdmins(boolean requireAuthenticator) throws Exception {
        List<AdminSeed> seeds = parseAccounts();
        validatePortfolioAccounts(seeds, requireAuthenticator);

        // The SQL is idempotent and creates only explicitly marked portfolio-demo branches.
        jdbcTemplate.execute(new ClassPathResource("demo/branches.sql")
            .getContentAsString(StandardCharsets.UTF_8));

        for (AdminSeed seed : seeds) {
            bootstrapAdmin(seed, requireAuthenticator);
        }
    }

    private List<AdminSeed> parseAccounts() {
        return java.util.Arrays.stream(accounts.split(";", -1)).map(record -> {
            String[] fields = record.split("\\|", -1);
            if (fields.length != 5) {
                throw new IllegalStateException(
                    "Each demo admin must be email|password|role|branch|totpSecret");
            }
            String branch = fields[3];
            String displayName = switch (fields[0].trim().toLowerCase(java.util.Locale.ROOT)) {
                case "superadmin@booktix.demo" -> "Javed Ali";
                case "karachi.admin@booktix.demo" -> "Aijaz Ali";
                case "lahore.admin@booktix.demo" -> "Ali Nawaz";
                case "islamabad.admin@booktix.demo" -> "Tariq Ali";
                default -> "";
            };
            return new AdminSeed(fields[0].trim(), fields[1], fields[2].trim(),
                branch.trim(), displayName, fields[4].trim());
        }).toList();
    }

    private void validatePortfolioAccounts(List<AdminSeed> seeds, boolean requireAuthenticator) {
        if (seeds.size() != 4) {
            throw new IllegalStateException("Configure exactly four BookTix demo administrator accounts");
        }
        Set<String> emails = new HashSet<>();
        Set<String> passwords = new HashSet<>();
        Set<String> authenticatorSecrets = new HashSet<>();
        for (AdminSeed seed : seeds) {
            String normalized = AccountService.normalizeEmail(seed.email());
            if (!EXPECTED_EMAILS.contains(normalized) || !emails.add(normalized)) {
                throw new IllegalStateException("Demo admin emails must be the four documented BookTix identities");
            }
            if (!List.of("BRANCH_ADMIN", "SUPER_ADMIN").contains(seed.role())) {
                throw new IllegalStateException("Demo admin role must be BRANCH_ADMIN or SUPER_ADMIN");
            }
            if (seed.password().length() < 12
                    || seed.password().getBytes(StandardCharsets.UTF_8).length > 72
                    || !passwords.add(seed.password())) {
                throw new IllegalStateException("Each demo admin requires a distinct 12-72 byte password");
            }
            String normalizedSecret = seed.totpSecret().replace("=", "").replaceAll("\\s", "")
                .toUpperCase(java.util.Locale.ROOT);
            if ((requireAuthenticator && normalizedSecret.isBlank())
                    || (!normalizedSecret.isBlank() && !authenticatorSecrets.add(normalizedSecret))) {
                throw new IllegalStateException("Every demo admin requires a distinct authenticator secret");
            }
        }
        if (!emails.equals(new HashSet<>(EXPECTED_EMAILS))) {
            throw new IllegalStateException("All four documented BookTix demo identities are required");
        }
        requireSeed(seeds, "superadmin@booktix.demo", "SUPER_ADMIN", "-");
        requireSeed(seeds, "karachi.admin@booktix.demo", "BRANCH_ADMIN", "Karachi");
        requireSeed(seeds, "lahore.admin@booktix.demo", "BRANCH_ADMIN", "Lahore");
        requireSeed(seeds, "islamabad.admin@booktix.demo", "BRANCH_ADMIN", "Islamabad");
    }

    private void requireSeed(List<AdminSeed> seeds, String email, String role, String branch) {
        boolean valid = seeds.stream().anyMatch(seed ->
            seed.email().equalsIgnoreCase(email)
                && seed.role().equals(role)
                && seed.branch().equals(branch));
        if (!valid) throw new IllegalStateException("Invalid role or branch assignment for " + email);
    }

    private void bootstrapAdmin(AdminSeed seed, boolean requireAuthenticator) {
        String normalizedEmail = AccountService.normalizeEmail(seed.email());
        List<Long> existingDemo = jdbcTemplate.query("""
            SELECT a.account_id
            FROM account a JOIN admin d USING (account_id)
            WHERE a.email_key = ? AND a.role = ? AND d.admin_type = ?
              AND d.demo_identity = true
            """, (rs, rowNum) -> rs.getLong(1), normalizedEmail, seed.role(), seed.role());

        long adminId;
        if (existingDemo.isEmpty()) {
            Integer anyExisting = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM account WHERE email_key = ?", Integer.class, normalizedEmail);
            if (anyExisting != null && anyExisting > 0) {
                throw new IllegalStateException("Refusing to overwrite a non-demo account: " + normalizedEmail);
            }
            adminId = jdbcTemplate.queryForObject("""
                INSERT INTO account (email, email_key, password_hash, role, status, email_verified_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP)
                RETURNING account_id
                """, Long.class, normalizedEmail, normalizedEmail,
                passwordEncoder.encode(seed.password()), seed.role());
            jdbcTemplate.update("""
                INSERT INTO admin (account_id, admin_type, status, display_name, demo_identity)
                VALUES (?, ?, 'ACTIVE', ?, true)
                """, adminId, seed.role(), seed.displayName());
        } else {
            if (existingDemo.size() != 1) {
                throw new IllegalStateException("Duplicate demo administrator identity: " + normalizedEmail);
            }
            adminId = existingDemo.getFirst();
            String existingHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM account WHERE account_id = ?", String.class, adminId);
            if ("!".equals(existingHash) || !passwordEncoder.matches(seed.password(), existingHash)) {
                jdbcTemplate.update("""
                    UPDATE account SET password_hash = ?, updated_at = CURRENT_TIMESTAMP,
                        failed_logins = 0, failure_window = NULL, reset_hash = NULL
                    WHERE account_id = ? AND role = ?
                    """, passwordEncoder.encode(seed.password()), adminId, seed.role());
            }
            jdbcTemplate.update("""
                UPDATE account SET status = 'ACTIVE',
                    email_verified_at = COALESCE(email_verified_at, CURRENT_TIMESTAMP)
                WHERE account_id = ? AND role = ?
                """, adminId, seed.role());
            jdbcTemplate.update("""
                UPDATE admin SET status = 'ACTIVE', display_name = ?,
                    invite_digest = NULL, invite_expires_at = NULL
                WHERE account_id = ? AND admin_type = ? AND demo_identity = true
                """, seed.displayName(), adminId, seed.role());
        }

        if (!"-".equals(seed.branch())) {
            Long branchId = jdbcTemplate.queryForObject("""
                SELECT branch_id FROM cinema_branch
                WHERE name = ? AND portfolio_demo = true AND status = 'ACTIVE'
                """, Long.class, "BookTix " + seed.branch());
            jdbcTemplate.update("""
                UPDATE admin_assignment SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP
                WHERE admin_id = ? AND status = 'ACTIVE' AND branch_id <> ?
                """, adminId, branchId);
            jdbcTemplate.update("""
                INSERT INTO admin_assignment (admin_id, branch_id, status)
                SELECT ?, ?, 'ACTIVE'
                WHERE NOT EXISTS (
                    SELECT 1 FROM admin_assignment
                    WHERE admin_id = ? AND branch_id = ? AND status = 'ACTIVE'
                )
                """, adminId, branchId, adminId, branchId);
        } else {
            jdbcTemplate.update("""
                UPDATE admin_assignment SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP
                WHERE admin_id = ? AND status = 'ACTIVE'
                """, adminId);
        }

        if (!seed.totpSecret().isBlank()) {
            secondFactorService.provisionAuthenticator(adminId, seed.totpSecret());
        } else if (requireAuthenticator) {
            throw new IllegalStateException("Authenticator secret required for demo admin");
        }
    }

    private void bootstrapSingleAdmin() {
        validateSingleConfiguration();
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

    private void validateSingleConfiguration() {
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
