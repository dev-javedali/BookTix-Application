package com.booktix.cinema;

import com.booktix.identity.ApiError;
import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import com.booktix.security.AdminSecondFactorService;
import com.booktix.security.TotpService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.http.ResponseEntity;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

@RestController
@Transactional
public class BranchInvitations {
    private final JdbcTemplate db;
    private final ApplicationEventPublisher events;
    private final CinemaService cinema;
    private final PasswordEncoder encoder;
    private final TotpService totp;
    private final AdminSecondFactorService factors;
    private final SecureRandom random = new SecureRandom();

    BranchInvitations(
            JdbcTemplate db,
            ApplicationEventPublisher events,
            CinemaService cinema,
            PasswordEncoder encoder,
            TotpService totp,
            AdminSecondFactorService factors) {
        this.db = db;
        this.events = events;
        this.cinema = cinema;
        this.encoder = encoder;
        this.totp = totp;
        this.factors = factors;
    }

    record Invite(@NotBlank @Email @Size(max = 254) String email) {}

    record Accept(
            @NotBlank @Size(max = 64) String token,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotNull @Pattern(regexp = "[A-Z2-7]{32}") String secret,
            @NotNull @Pattern(regexp = "[0-9]{6}") String code) {}

    private byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @PostMapping("/api/v1/admin/cinema/invitations")
    public ResponseEntity<?> invite(
            @AuthenticationPrincipal AccountPrincipal actor, @Valid @RequestBody Invite input) {
        cinema.require(actor, "SUPER_ADMIN");
        String email = input.email().toLowerCase(Locale.ROOT);
        var created =
                db.queryForList(
                        """
                        INSERT INTO account(email,email_key,password_hash,role,status)
                        VALUES (?,?,'!','BRANCH_ADMIN','PENDING') ON CONFLICT (email_key) DO NOTHING RETURNING account_id
                        """,
                        Long.class,
                        email,
                        email);
        if (!created.isEmpty()) {
            db.update(
                    "INSERT INTO admin(account_id,admin_type,status) VALUES"
                        + " (?,'BRANCH_ADMIN','PENDING')",
                    created.getFirst());
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var ids =
                db.queryForList(
                        """
                        UPDATE admin d SET invite_digest=?, invite_expires_at=now()+interval '24 hours'
                        FROM account a WHERE d.account_id=a.account_id AND a.email_key=? AND a.status='PENDING'
                        AND d.admin_type='BRANCH_ADMIN' AND d.status='PENDING' RETURNING d.account_id
                        """,
                        Long.class,
                        digest(token),
                        email);
        if (ids.isEmpty())
            return ResponseEntity.status(409)
                    .body(new ApiError(false, "Email already registered", List.of()));
        cinema.audit(actor, "INVITE", "ADMIN", ids.getFirst());
        events.publishEvent(new InvitationDelivery.Invitation(actor.accountId(),ids.getFirst(),email,token));
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(ApiResponse.ok("Invitation issued", token));
    }

    @PostMapping("/api/v1/auth/branch-invitations/accept")
    public ResponseEntity<?> accept(@Valid @RequestBody Accept input) {
        var ids =
                db.queryForList(
                        """
                        SELECT account_id FROM admin WHERE invite_digest=? AND invite_expires_at>clock_timestamp()
                          AND status='PENDING' AND (admin_type='BRANCH_ADMIN' OR (admin_type='SUPER_ADMIN' AND demo_identity)) FOR UPDATE
                        """,
                        Long.class,
                        digest(input.token()));
        if (ids.isEmpty()
                || input.password().getBytes(StandardCharsets.UTF_8).length > 72
                || !totp.verify(input.secret(), input.code(), Instant.now())) {
            return ResponseEntity.badRequest()
                    .body(new ApiError(false, "Check invitation, password and OTP", List.of()));
        }
        long id = ids.getFirst();
        factors.provisionAuthenticator(id, input.secret());
        db.update(
                "UPDATE admin SET status='ACTIVE',invite_digest=NULL,invite_expires_at=NULL WHERE"
                    + " account_id=?",
                id);
        db.update(
                "UPDATE account SET status='ACTIVE',password_hash=?,updated_at=now() WHERE"
                    + " account_id=?",
                encoder.encode(input.password()),
                id);
        db.update(
                """
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome)
                VALUES (?,'ACCEPT_INVITE','ADMIN',?,'SUCCESS')
                """,
                id,
                Long.toString(id));
        return ResponseEntity.ok().header("Cache-Control","no-store").body(
                ApiResponse.ok("Save your single-use recovery codes", factors.generateRecoveryCodes(id)));
    }

    @PostMapping("/api/v1/admin/cinema/staff/{id}/deactivate")
    public ResponseEntity<?> deactivate(
            @AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id) {
        cinema.require(actor, "SUPER_ADMIN");
        if (db.update(
                        """
                        UPDATE admin SET status='INACTIVE', invite_digest=NULL,invite_expires_at=NULL
                        WHERE account_id=? AND admin_type='BRANCH_ADMIN' AND status IN ('ACTIVE','PENDING')
                        """,
                        id)
                != 1)
            return ResponseEntity.status(409)
                    .body(new ApiError(false, "Staff unavailable", List.of()));
        db.update("UPDATE account SET status='SUSPENDED',updated_at=now() WHERE account_id=?", id);
        db.update(
                "UPDATE session SET revoked_at=clock_timestamp() WHERE account_id=? AND revoked_at"
                    + " IS NULL",
                id);
        db.update(
                """
                UPDATE admin_assignment SET revoked_at=clock_timestamp(),status='REVOKED'
                WHERE admin_id=? AND status='ACTIVE'
                """,
                id);
        return ResponseEntity.ok(
                ApiResponse.ok("Access revoked", cinema.audit(actor, "DEACTIVATE", "ADMIN", id)));
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<ApiError> denied() {
        return ResponseEntity.status(403).body(new ApiError(false, "Access denied", List.of()));
    }
}
