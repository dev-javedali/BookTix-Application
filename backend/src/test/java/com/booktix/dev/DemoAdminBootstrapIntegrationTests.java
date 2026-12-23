package com.booktix.dev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.booktix.security.AdminSecondFactorService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DemoAdminBootstrapIntegrationTests {

    private static final String SUPER_PASSWORD = "Local-super-admin-password-2026!";
    private static final String KARACHI_PASSWORD = "Local-karachi-admin-password-2026!";
    private static final String LAHORE_PASSWORD = "Local-lahore-admin-password-2026!";
    private static final String ISLAMABAD_PASSWORD = "Local-islamabad-admin-password-2026!";

    private static final String SUPER_TOTP = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final String KARACHI_TOTP = "KRUGS4ZANFZSAYJAO5UGK4TUMVZWK3TE";
    private static final String LAHORE_TOTP = "MFRGGZDFMZTWQ2LKNNWG23TPOI======";
    private static final String ISLAMABAD_TOTP = "ONSWG4TFOQXG2ZLSNFWGS3TPOI======";

    private record Seed(String email, String password, String role, String branch, String secret) {}

    private static final List<Seed> SEEDS = List.of(
        new Seed("superadmin@booktix.demo", SUPER_PASSWORD, "SUPER_ADMIN", "-", SUPER_TOTP),
        new Seed("karachi.admin@booktix.demo", KARACHI_PASSWORD, "BRANCH_ADMIN", "Karachi", KARACHI_TOTP),
        new Seed("lahore.admin@booktix.demo", LAHORE_PASSWORD, "BRANCH_ADMIN", "Lahore", LAHORE_TOTP),
        new Seed("islamabad.admin@booktix.demo", ISLAMABAD_PASSWORD, "BRANCH_ADMIN", "Islamabad", ISLAMABAD_TOTP)
    );

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AdminSecondFactorService secondFactorService;
    @Autowired private MockMvc mockMvc;

    @Test
    void fourPortfolioAdminsAreActiveCanCompleteTotpLoginAndStayInTheirBranch() throws Exception {
        DemoAdminBootstrap bootstrap = bootstrap();
        bootstrap.run(new DefaultApplicationArguments());

        Map<String, Long> adminIds = adminIds();
        assertEquals(4, adminIds.size());

        Map<String, Long> branchIds = branchIds();
        assertEquals(3, branchIds.size());

        for (Seed seed : SEEDS) {
            long adminId = adminIds.get(seed.email());
            assertEquals("ACTIVE", jdbcTemplate.queryForObject(
                "SELECT status FROM account WHERE account_id=?", String.class, adminId));
            assertEquals(seed.role(), jdbcTemplate.queryForObject(
                "SELECT role FROM account WHERE account_id=?", String.class, adminId));
            assertEquals("ACTIVE", jdbcTemplate.queryForObject(
                "SELECT status FROM admin WHERE account_id=?", String.class, adminId));
            assertTrue(passwordEncoder.matches(seed.password(), jdbcTemplate.queryForObject(
                "SELECT password_hash FROM account WHERE account_id=?", String.class, adminId)));
            assertTrue(secondFactorService.hasEnabledAuthenticator(adminId));

            long assignmentCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM admin_assignment WHERE admin_id=? AND status='ACTIVE' AND revoked_at IS NULL",
                Long.class, adminId);
            assertEquals(seed.branch().equals("-") ? 0L : 1L, assignmentCount);
        }

        List<String> encryptedSecrets = SEEDS.stream().map(seed -> {
            long id = adminIds.get(seed.email());
            return HexFormat.of().formatHex(jdbcTemplate.queryForObject(
                "SELECT encrypted_secret FROM admin_authenticator WHERE admin_id=?",
                byte[].class, id));
        }).toList();
        assertEquals(4, encryptedSecrets.stream().distinct().count());

        // Running the local bootstrap a second time must not duplicate identities,
        // duplicate active assignments, or silently rotate an existing authenticator.
        bootstrap.run(new DefaultApplicationArguments());
        assertEquals(adminIds, adminIds());
        assertEquals(encryptedSecrets, SEEDS.stream().map(seed -> {
            long id = adminIds.get(seed.email());
            return HexFormat.of().formatHex(jdbcTemplate.queryForObject(
                "SELECT encrypted_secret FROM admin_authenticator WHERE admin_id=?",
                byte[].class, id));
        }).toList());

        for (Seed seed : SEEDS) {
            MockHttpSession session = beginStaffLogin(seed);
            mockMvc.perform(post("/api/v1/auth/totp/verify")
                    .session(session)
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"code\":\"" + currentTotp(seed.secret()) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authenticated").value(true))
                .andExpect(jsonPath("$.data.account.role").value(seed.role()));

            if (seed.branch().equals("-")) {
                mockMvc.perform(get("/api/v1/admin/branches").session(session))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));
            } else {
                long ownBranch = branchIds.get(seed.branch());
                mockMvc.perform(get("/api/v1/admin/branches/" + ownBranch).session(session))
                    .andExpect(status().isOk());
                for (Map.Entry<String, Long> other : branchIds.entrySet()) {
                    if (!other.getKey().equals(seed.branch())) {
                        mockMvc.perform(get("/api/v1/admin/branches/" + other.getValue()).session(session))
                            .andExpect(status().isForbidden());
                    }
                }
            }
        }
    }

    @Test
    void bootstrapRejectsDuplicateOrIncompleteAdminCredentialsBeforeWritingAccounts() throws Exception {
        String duplicate = String.join(";", accountRecord(SEEDS.get(0)), accountRecord(SEEDS.get(0)));
        DemoAdminBootstrap invalid = new DemoAdminBootstrap(
            jdbcTemplate, passwordEncoder, secondFactorService,
            true, duplicate, "", "", "BRANCH_ADMIN", "", "");

        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class,
            () -> invalid.run(new DefaultApplicationArguments()));

        List<Seed> sharedAuthenticatorSeeds = SEEDS.stream()
            .map(seed -> new Seed(seed.email(), seed.password(), seed.role(), seed.branch(), SUPER_TOTP))
            .toList();
        String sharedAuthenticatorAccounts = sharedAuthenticatorSeeds.stream()
            .map(DemoAdminBootstrapIntegrationTests::accountRecord)
            .collect(java.util.stream.Collectors.joining(";"));
        DemoAdminBootstrap sharedAuthenticator = new DemoAdminBootstrap(
            jdbcTemplate, passwordEncoder, secondFactorService,
            true, sharedAuthenticatorAccounts, "", "", "BRANCH_ADMIN", "", "");
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class,
            () -> sharedAuthenticator.run(new DefaultApplicationArguments()));

        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM account WHERE email_key IN (?,?,?,?)",
            Integer.class,
            "superadmin@booktix.demo",
            "karachi.admin@booktix.demo",
            "lahore.admin@booktix.demo",
            "islamabad.admin@booktix.demo");
        assertEquals(0, count);
    }

    private DemoAdminBootstrap bootstrap() {
        String accounts = SEEDS.stream().map(DemoAdminBootstrapIntegrationTests::accountRecord)
            .collect(java.util.stream.Collectors.joining(";"));
        return new DemoAdminBootstrap(
            jdbcTemplate, passwordEncoder, secondFactorService,
            true, accounts, "", "", "BRANCH_ADMIN", "", "");
    }

    private static String accountRecord(Seed seed) {
        return String.join("|", seed.email(), seed.password(), seed.role(), seed.branch(), seed.secret());
    }

    private Map<String, Long> adminIds() {
        return jdbcTemplate.query("""
            SELECT email_key, account_id FROM account
            WHERE email_key IN ('superadmin@booktix.demo','karachi.admin@booktix.demo',
                'lahore.admin@booktix.demo','islamabad.admin@booktix.demo')
            ORDER BY email_key
            """, rs -> {
                java.util.Map<String, Long> result = new java.util.LinkedHashMap<>();
                while (rs.next()) result.put(rs.getString("email_key"), rs.getLong("account_id"));
                return result;
            });
    }

    private Map<String, Long> branchIds() {
        return jdbcTemplate.query("""
            SELECT replace(name, 'BookTix ', '') AS city, branch_id
            FROM cinema_branch
            WHERE portfolio_demo=true AND name IN ('BookTix Karachi','BookTix Lahore','BookTix Islamabad')
            ORDER BY name
            """, rs -> {
                java.util.Map<String, Long> result = new java.util.LinkedHashMap<>();
                while (rs.next()) result.put(rs.getString("city"), rs.getLong("branch_id"));
                return result;
            });
    }

    private MockHttpSession beginStaffLogin(Seed seed) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/staff/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email":"%s","password":"%s"}
                    """.formatted(seed.email(), seed.password())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(false))
            .andExpect(jsonPath("$.data.twoFactorRequired").value(true))
            .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static String currentTotp(String base32Secret) throws Exception {
        byte[] secret = decodeBase32(base32Secret);
        long counter = Instant.now().getEpochSecond() / 30;
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret, "HmacSHA1"));
        byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(counter).array());
        int offset = hash[hash.length - 1] & 0x0f;
        int binary = ((hash[offset] & 0x7f) << 24)
            | ((hash[offset + 1] & 0xff) << 16)
            | ((hash[offset + 2] & 0xff) << 8)
            | (hash[offset + 3] & 0xff);
        return String.format(java.util.Locale.ROOT, "%06d", binary % 1_000_000);
    }

    private static byte[] decodeBase32(String value) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        String normalized = value.replace("=", "").replaceAll("\\s", "");
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char character : normalized.toCharArray()) {
            int digit = alphabet.indexOf(character);
            if (digit < 0) throw new IllegalArgumentException("Invalid Base32 test secret");
            buffer = (buffer << 5) | digit;
            bits += 5;
            if (bits >= 8) {
                output.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return output.toByteArray();
    }
}
