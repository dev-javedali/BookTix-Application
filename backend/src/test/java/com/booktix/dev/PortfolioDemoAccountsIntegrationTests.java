package com.booktix.dev;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.booktix.security.AdminSecondFactorService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

@SpringBootTest(properties = {
    "booktix.portfolio-demo.enabled=true",
    "booktix.portfolio-demo.require-2fa=false",
    "booktix.portfolio-demo.seed-on-startup=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PortfolioDemoAccountsIntegrationTests {
    private record Seed(String email, String password, String role, String branch) {}
    // Test-only credentials; never used or configured in a hosted deployment.
    private static final List<Seed> ADMINS = List.of(
        new Seed("superadmin@booktix.demo", "test-only-super-123!", "SUPER_ADMIN", "-"),
        new Seed("karachi.admin@booktix.demo", "test-only-karachi-123!", "BRANCH_ADMIN", "Karachi"),
        new Seed("lahore.admin@booktix.demo", "test-only-lahore-123!", "BRANCH_ADMIN", "Lahore"),
        new Seed("islamabad.admin@booktix.demo", "test-only-islamabad-123!", "BRANCH_ADMIN", "Islamabad")
    );
    private static final String CUSTOMER_PASSWORD = "test-only-customer-123!";

    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder encoder;
    @Autowired AdminSecondFactorService secondFactorService;
    @Autowired MockMvc mockMvc;

    private PortfolioDemoAccounts bootstrap(boolean enabled, String customerPassword) {
        String records = ADMINS.stream()
            .map(seed -> String.join("|", seed.email(), seed.password(), seed.role(), seed.branch(), ""))
            .collect(java.util.stream.Collectors.joining(";"));
        return new PortfolioDemoAccounts(db, encoder, secondFactorService, enabled, false, records, customerPassword);
    }

    @Test
    void fiveAccountsSeedIdempotentlyAndStaffLoginNeedsNoOtpInPortfolioMode() throws Exception {
        var runner = bootstrap(true, CUSTOMER_PASSWORD);
        runner.run(new DefaultApplicationArguments());
        Map<String, Long> original = ids();
        assertEquals(5, original.size());
        runner.run(new DefaultApplicationArguments());
        assertEquals(original, ids());
        for (Seed seed : ADMINS) {
            long id = original.get(seed.email());
            assertTrue(encoder.matches(seed.password(),
                db.queryForObject("SELECT password_hash FROM account WHERE account_id=?", String.class, id)));
            assertFalse(secondFactorService.hasEnabledAuthenticator(id));
            mockMvc.perform(post("/api/v1/auth/staff/login").with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(loginJson(seed.email(), "wrong-password")))
                .andExpect(status().isUnauthorized());
            MockHttpSession session = login(seed.email(), seed.password(), seed.role(), true);
            mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value(seed.role()));
            if (seed.branch().equals("-")) {
                mockMvc.perform(get("/api/v1/admin/branches").session(session))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));
            } else {
                for (String city : List.of("Karachi", "Lahore", "Islamabad")) {
                    long branch = db.queryForObject("SELECT branch_id FROM cinema_branch WHERE portfolio_demo AND name=?",
                        Long.class, "BookTix " + city);
                    mockMvc.perform(get("/api/v1/admin/branches/" + branch).session(session))
                        .andExpect(seed.branch().equals(city) ? status().isOk() : status().isForbidden());
                }
            }
            mockMvc.perform(post("/api/v1/auth/logout").with(csrf()).session(session))
                .andExpect(status().isOk());
            login(seed.email(), seed.password(), seed.role(), true);
        }
        MockHttpSession customer = login(PortfolioDemoAccounts.CUSTOMER_EMAIL, CUSTOMER_PASSWORD, "CUSTOMER", false);
        mockMvc.perform(get("/api/v1/admin/branches").session(customer)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/auth/me").session(customer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.email").value(PortfolioDemoAccounts.CUSTOMER_EMAIL));
        assertTrue(Boolean.TRUE.equals(db.queryForObject("""
            SELECT email_verified_at IS NOT NULL FROM account WHERE email_key=?
            """, Boolean.class, PortfolioDemoAccounts.CUSTOMER_EMAIL)));
        mockMvc.perform(post("/api/v1/auth/staff/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content(loginJson(PortfolioDemoAccounts.CUSTOMER_EMAIL, CUSTOMER_PASSWORD)))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content(loginJson(ADMINS.getFirst().email(), ADMINS.getFirst().password())))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void unmarkedAdminStillRequiresTotpEvenWhenDemoModeOmitsIt() throws Exception {
        String email = "ordinary-" + UUID.randomUUID() + "@booktix.demo";
        String password = "ordinary-test-password!";
        long id = db.queryForObject("""
            INSERT INTO account(email,email_key,password_hash,role,status)
            VALUES(?,?,?,'SUPER_ADMIN','ACTIVE') RETURNING account_id
            """, Long.class, email, email, encoder.encode(password));
        db.update("INSERT INTO admin(account_id,admin_type,status) VALUES (?,'SUPER_ADMIN','ACTIVE')", id);
        secondFactorService.provisionAuthenticator(id, "JBSWY3DPEHPK3PXP");
        MvcResult pending = mockMvc.perform(post("/api/v1/auth/staff/login").with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(loginJson(email,password)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(false))
            .andExpect(jsonPath("$.data.twoFactorRequired").value(true)).andReturn();
        mockMvc.perform(get("/api/v1/admin/branches").session((MockHttpSession) pending.getRequest().getSession(false)))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void disabledModeAndReusedPasswordAreRejectedBeforeSeeding() {
        assertThrows(IllegalStateException.class, () -> bootstrap(false, CUSTOMER_PASSWORD).run(new DefaultApplicationArguments()));
        assertThrows(IllegalStateException.class, () -> bootstrap(true, ADMINS.getFirst().password()).run(new DefaultApplicationArguments()));
        assertTrue(ids().isEmpty());
    }

    private Map<String, Long> ids() {
        return db.query("""
            SELECT email_key, account_id FROM account WHERE email_key IN
            ('superadmin@booktix.demo','karachi.admin@booktix.demo','lahore.admin@booktix.demo',
             'islamabad.admin@booktix.demo','customer@booktix.demo')
            """, rs -> {
                var result = new java.util.HashMap<String, Long>();
                while (rs.next()) result.put(rs.getString(1), rs.getLong(2));
                return result;
            });
    }

    private MockHttpSession login(String email, String password, String role, boolean staff) throws Exception {
        MvcResult result = mockMvc.perform(post(staff ? "/api/v1/auth/staff/login" : "/api/v1/auth/login")
            .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(loginJson(email,password)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.authenticated").value(true))
            .andExpect(jsonPath("$.data.twoFactorRequired").value(false))
            .andExpect(jsonPath("$.data.account.role").value(role)).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static String loginJson(String email, String password) {
        return """
            {"email":"%s","password":"%s"}
            """.formatted(email,password);
    }
}
