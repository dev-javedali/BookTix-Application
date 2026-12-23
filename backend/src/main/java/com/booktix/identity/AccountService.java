package com.booktix.identity;

import com.booktix.identity.IdentityDtos.AccountProfile;
import com.booktix.identity.IdentityDtos.PasswordChangeRequest;
import com.booktix.identity.IdentityDtos.ProfileUpdateRequest;
import com.booktix.identity.IdentityDtos.RegistrationRequest;
import com.booktix.identity.SessionService;
import com.booktix.security.AccountPrincipal;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;

    public AccountService(
        JdbcTemplate jdbcTemplate,
        PasswordEncoder passwordEncoder,
        SessionService sessionService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.sessionService = sessionService;
    }

    @Transactional
    public AccountProfile register(RegistrationRequest request) {
        String email = normalizeEmail(request.email());
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidPasswordException();
        }
        List<Long> inserted = jdbcTemplate.query("""
            INSERT INTO account (email, email_key, password_hash, role, status)
            VALUES (?, ?, ?, 'CUSTOMER', 'ACTIVE')
            ON CONFLICT (email_key) DO NOTHING
            RETURNING account_id
            """, (rs, rowNum) -> rs.getLong(1),
            email, email, passwordEncoder.encode(request.password()));
        if (inserted.isEmpty()) {
            throw new DuplicateEmailException();
        }
        long accountId = inserted.getFirst();
        jdbcTemplate.update("""
            INSERT INTO customer (account_id, full_name, phone)
            VALUES (?, ?, ?)
            """, accountId, request.fullName().trim(), normalizePhone(request.phone()));
        return getProfile(accountId);
    }

    public AccountProfile getProfile(long accountId) {
        return jdbcTemplate.queryForObject("""
            SELECT a.account_id, a.email, a.role, coalesce(c.full_name, ad.display_name) AS full_name, c.phone, a.email_verified_at IS NOT NULL AS verified
            FROM account a
            LEFT JOIN customer c ON c.account_id = a.account_id LEFT JOIN admin ad ON ad.account_id=a.account_id
            WHERE a.account_id = ?
              AND a.status = 'ACTIVE'
            """, (rs, rowNum) -> new AccountProfile(
            rs.getLong("account_id"),
            rs.getString("email"),
            rs.getString("role"),
            rs.getString("full_name"),
            rs.getString("phone"), rs.getBoolean("verified")
        ), accountId);
    }

    @Transactional
    public AccountProfile updateProfile(long accountId, ProfileUpdateRequest request) {
        int updated = jdbcTemplate.update("""
            UPDATE customer
            SET full_name = ?, phone = ?
            WHERE account_id = ?
            """, request.fullName().trim(), normalizePhone(request.phone()), accountId);
        if (updated != 1) {
            throw new IllegalStateException("Customer profile was not found");
        }
        return getProfile(accountId);
    }

    @Transactional
    public void changePassword(
        AccountPrincipal principal,
        PasswordChangeRequest request,
        HttpSession httpSession
    ) {
        if (request.newPassword().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidPasswordException();
        }
        String currentHash = jdbcTemplate.queryForObject(
            "SELECT password_hash FROM account WHERE account_id = ? AND status = 'ACTIVE'",
            String.class,
            principal.accountId());
        if (!passwordEncoder.matches(request.currentPassword(), currentHash)) {
            throw new IncorrectCurrentPasswordException();
        }
        jdbcTemplate.update("""
            UPDATE account
            SET password_hash = ?, reset_hash=NULL, updated_at = CURRENT_TIMESTAMP
            WHERE account_id = ?
            """, passwordEncoder.encode(request.newPassword()), principal.accountId());
        Long currentSessionId = sessionService.currentSessionId(httpSession);
        if (currentSessionId != null) {
            sessionService.revokeOthers(principal.accountId(), currentSessionId);
        }
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        return phone.trim();
    }
}
