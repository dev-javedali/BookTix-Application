package com.booktix.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminSecondFactorService {

    private static final int RECOVERY_CODE_COUNT = 10;
    private final JdbcTemplate jdbcTemplate;
    private final TotpService totpService;
    private final SecureRandom secureRandom = new SecureRandom();
    private final String recoveryPepper;

    public AdminSecondFactorService(
        JdbcTemplate jdbcTemplate,
        TotpService totpService,
        @Value("${booktix.security.recovery-code-pepper:}") String recoveryPepper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.totpService = totpService;
        this.recoveryPepper = recoveryPepper;
    }

    public boolean hasEnabledAuthenticator(long adminId) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM admin_authenticator
            WHERE admin_id = ?
              AND enabled_at IS NOT NULL
            """, Integer.class, adminId);
        return count != null && count == 1;
    }

    public boolean verifyTotp(long adminId, String code) {
        List<byte[]> secrets = jdbcTemplate.query("""
            SELECT encrypted_secret
            FROM admin_authenticator
            WHERE admin_id = ?
              AND enabled_at IS NOT NULL
            """, (rs, rowNum) -> rs.getBytes("encrypted_secret"), adminId);
        if (secrets.isEmpty()) {
            return false;
        }
        String secret = totpService.decrypt(secrets.getFirst());
        return totpService.verify(secret, code, Instant.now());
    }

    @Transactional
    public void provisionAuthenticator(long adminId, String base32Secret) {
        byte[] encrypted = totpService.encrypt(base32Secret);
        jdbcTemplate.update("""
            INSERT INTO admin_authenticator (admin_id, encrypted_secret, enabled_at)
            VALUES (?, ?, CURRENT_TIMESTAMP)
            ON CONFLICT (admin_id) DO NOTHING
            """, adminId, encrypted);
    }

    @Transactional
    public boolean consumeRecoveryCode(long adminId, String suppliedCode) {
        String digest = digest(normalizeRecoveryCode(suppliedCode));
        List<Long> matches = jdbcTemplate.query("""
            SELECT recovery_code_id
            FROM admin_recovery_code
            WHERE admin_id = ?
              AND code_digest = decode(?, 'hex')
              AND consumed_at IS NULL
            FOR UPDATE
            """, (rs, rowNum) -> rs.getLong(1), adminId, digest);
        if (matches.isEmpty()) {
            return false;
        }
        return jdbcTemplate.update("""
            UPDATE admin_recovery_code
            SET consumed_at = CURRENT_TIMESTAMP
            WHERE recovery_code_id = ?
              AND consumed_at IS NULL
            """, matches.getFirst()) == 1;
    }

    @Transactional
    public List<String> generateRecoveryCodes(long adminId) {
        if (!hasEnabledAuthenticator(adminId)) {
            throw new IllegalStateException("Enable an authenticator before generating recovery codes");
        }
        jdbcTemplate.update("""
            UPDATE admin_recovery_code
            SET consumed_at = CURRENT_TIMESTAMP
            WHERE admin_id = ?
              AND consumed_at IS NULL
            """, adminId);

        List<String> codes = new ArrayList<>(RECOVERY_CODE_COUNT);
        for (int index = 0; index < RECOVERY_CODE_COUNT; index++) {
            byte[] random = new byte[8];
            secureRandom.nextBytes(random);
            String raw = HexFormat.of().withUpperCase().formatHex(random);
            String code = raw.substring(0, 4) + "-" + raw.substring(4, 8)
                + "-" + raw.substring(8, 12) + "-" + raw.substring(12, 16);
            codes.add(code);
            jdbcTemplate.update("""
                INSERT INTO admin_recovery_code (admin_id, code_digest)
                VALUES (?, decode(?, 'hex'))
                """, adminId, digest(normalizeRecoveryCode(code)));
        }
        return List.copyOf(codes);
    }

    private String digest(String normalizedCode) {
        if (recoveryPepper == null || recoveryPepper.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("Recovery-code pepper must contain at least 32 bytes");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(recoveryPepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(normalizedCode.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not process recovery code", ex);
        }
    }

    private static String normalizeRecoveryCode(String code) {
        return code.replace("-", "").replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
    }
}
