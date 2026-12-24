package com.booktix.dev;

import com.booktix.security.AdminSecondFactorService;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Opt-in bootstrap for a dedicated, synthetic-data portfolio deployment. */
@Component
@ConditionalOnProperty(name = "booktix.portfolio-demo.seed-on-startup", havingValue = "true")
public class PortfolioDemoAccounts implements ApplicationRunner {
    static final String CUSTOMER_EMAIL = "customer@booktix.demo";
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final AdminSecondFactorService secondFactorService;
    private final boolean enabled;
    private final boolean require2fa;
    private final String adminAccounts;
    private final String customerPassword;

    public PortfolioDemoAccounts(
        JdbcTemplate db,
        PasswordEncoder encoder,
        AdminSecondFactorService secondFactorService,
        @Value("${booktix.portfolio-demo.enabled:false}") boolean enabled,
        @Value("${booktix.portfolio-demo.require-2fa:true}") boolean require2fa,
        @Value("${booktix.demo-admin.accounts:}") String adminAccounts,
        @Value("${booktix.portfolio-demo.customer-password:}") String customerPassword
    ) {
        this.db = db;
        this.encoder = encoder;
        this.secondFactorService = secondFactorService;
        this.enabled = enabled;
        this.require2fa = require2fa;
        this.adminAccounts = adminAccounts;
        this.customerPassword = customerPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments ignored) throws Exception {
        if (!enabled) {
            throw new IllegalStateException("Portfolio seeding requires explicit portfolio demo mode");
        }
        if (adminAccounts.isBlank() || customerPassword.length() < 12
                || customerPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Configure all four admin passwords and a distinct 12-72 byte customer password");
        }
        if (Arrays.stream(adminAccounts.split(";", -1))
                .map(record -> record.split("\\|", -1))
                .anyMatch(fields -> fields.length != 5 || customerPassword.equals(fields[1]))) {
            throw new IllegalStateException("Invalid administrator records or reused customer password");
        }
        // Serialize seeding with the existing invitation-based portfolio setup.
        db.execute("SELECT pg_advisory_xact_lock(72645812)");
        DemoAdminBootstrap bootstrap = new DemoAdminBootstrap(db, encoder, secondFactorService,
            true, adminAccounts, "", "", "BRANCH_ADMIN", "", "");
        bootstrap.bootstrapPortfolioAdmins(require2fa);
        seedCustomer();
        // Stable, idempotent demo showtimes for the customer booking experience.
        db.execute(new ClassPathResource("demo/schedule.sql").getContentAsString(StandardCharsets.UTF_8));
    }

    private void seedCustomer() {
        List<Long> existing = db.queryForList("""
            SELECT a.account_id FROM account a JOIN customer c USING (account_id)
            WHERE a.email_key = ? AND a.role = 'CUSTOMER' AND c.demo_identity
            """, Long.class, CUSTOMER_EMAIL);
        if (existing.isEmpty()) {
            if (Boolean.TRUE.equals(db.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM account WHERE email_key = ?)", Boolean.class, CUSTOMER_EMAIL))) {
                throw new IllegalStateException("Refusing to overwrite a non-demo customer");
            }
            long id = db.queryForObject("""
                INSERT INTO account(email, email_key, password_hash, role, status, email_verified_at)
                VALUES (?, ?, ?, 'CUSTOMER', 'ACTIVE', CURRENT_TIMESTAMP) RETURNING account_id
                """, Long.class, CUSTOMER_EMAIL, CUSTOMER_EMAIL, encoder.encode(customerPassword));
            db.update("INSERT INTO customer(account_id, full_name, demo_identity) VALUES (?, 'Demo Customer', true)", id);
        } else {
            if (existing.size() != 1) throw new IllegalStateException("Duplicate demo customer");
            long id = existing.getFirst();
            String hash = db.queryForObject("SELECT password_hash FROM account WHERE account_id = ?", String.class, id);
            if (!encoder.matches(customerPassword, hash)) {
                db.update("""
                    UPDATE account SET password_hash = ?, failed_logins = 0, failure_window = NULL,
                        reset_hash = NULL, updated_at = CURRENT_TIMESTAMP WHERE account_id = ?
                    """, encoder.encode(customerPassword), id);
            }
            db.update("""
                UPDATE account SET status = 'ACTIVE', email_verified_at = COALESCE(email_verified_at, CURRENT_TIMESTAMP)
                WHERE account_id = ? AND role = 'CUSTOMER'
                """, id);
        }
    }
}
