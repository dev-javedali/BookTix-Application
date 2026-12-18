package com.booktix;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.booktix.identity.AccountService;
import com.booktix.identity.IdentityDtos.RegistrationRequest;
import com.booktix.security.AdminSecondFactorService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IdentityIntegrationTests {

    private static final String PASSWORD = "BookTix-test-password-2026";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountService accountService;

    @Autowired
    private AdminSecondFactorService secondFactorService;

    @Autowired
    private PasswordEncoder passwordEncoder;
    @Test
    void staffAndCustomerCredentialsCannotCrossPortals() throws Exception {
        String customer = uniqueEmail();
        accountService.register(new RegistrationRequest("Customer", customer, PASSWORD, null));
        long id = createAdmin("SUPER_ADMIN", null);
        String staff = jdbcTemplate.queryForObject("SELECT email FROM account WHERE account_id=?", String.class,id);
        for (String email : java.util.List.of(customer,staff)) {
            mockMvc.perform(post(email.equals(customer)?"/api/v1/auth/staff/login":"/api/v1/auth/login")
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(loginJson(email,PASSWORD)))
                .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void legacyPasswordUpgradeOnlyFollowsSuccessfulAuthentication() throws Exception {
        String email=uniqueEmail();
        accountService.register(new RegistrationRequest("Upgrade", email, PASSWORD, null));
        String sql="SELECT password_hash FROM account WHERE email_key=?";
        org.junit.jupiter.api.Assertions.assertTrue(jdbcTemplate.queryForObject(sql,String.class,email).startsWith("{argon2id}$argon2id$"));
        String legacy="{bcrypt}"+new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(PASSWORD);
        jdbcTemplate.update("UPDATE account SET password_hash=? WHERE email_key=?",legacy,email);
        mockMvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content(loginJson(email,"incorrect-password"))).andExpect(status().isUnauthorized());
        org.junit.jupiter.api.Assertions.assertEquals(legacy,jdbcTemplate.queryForObject(sql,String.class,email));
        loginCustomer(email);
        String upgraded=jdbcTemplate.queryForObject(sql,String.class,email);
        org.junit.jupiter.api.Assertions.assertTrue(upgraded.startsWith("{argon2id}$argon2id$"));
        org.junit.jupiter.api.Assertions.assertTrue(passwordEncoder.matches(PASSWORD,upgraded));
        loginCustomer(email);
        org.junit.jupiter.api.Assertions.assertEquals(upgraded,jdbcTemplate.queryForObject(sql,String.class,email));
    }

    @Test
    void fiveFailuresTemporarilyBlockLogin() throws Exception {
        String email=uniqueEmail();
        accountService.register(new RegistrationRequest("Limit", email, PASSWORD,null));
        for(int i=0;i<6;i++) {
            mockMvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email,i==5?PASSWORD:"wrong-password"))).andExpect(status().isUnauthorized());
        }
        jdbcTemplate.update("UPDATE account SET failure_window=now()-interval '16 minutes' WHERE email_key=?",email);
        loginCustomer(email);
    }


    @Test
    void registrationNormalizesEmailHashesPasswordAndRejectsDuplicate() throws Exception {
        String email = uniqueEmail();
        String registration = registrationJson("  " + email.toUpperCase() + "  ");

        mockMvc.perform(post("/api/v1/auth/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(registration))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.email").value(email));

        String encodedPassword = jdbcTemplate.queryForObject(
            "SELECT password_hash FROM account WHERE email_key = ?",
            String.class,
            email);
        org.junit.jupiter.api.Assertions.assertNotEquals(PASSWORD, encodedPassword);
        org.junit.jupiter.api.Assertions.assertTrue(passwordEncoder.matches(PASSWORD, encodedPassword));

        mockMvc.perform(post("/api/v1/auth/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(registrationJson(email)))
            .andExpect(status().isConflict());
    }

    @Test
    void browserCsrfSessionTokenAndHeaderAllowStateChangingRequest() throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isNotEmpty())
            .andReturn();
        MockHttpSession csrfSession = (MockHttpSession) csrfResult.getRequest().getSession(false);
        String csrfToken = csrfResult.getResponse().getContentAsString()
            .replaceAll(".*\"data\":\"([^\"]+)\".*", "$1");

        mockMvc.perform(post("/api/v1/auth/register")
                .session(csrfSession)
                .header("X-CSRF-TOKEN", csrfToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(registrationJson(uniqueEmail())))
            .andExpect(status().isCreated());
    }

    @Test
    void csrfTokenIsRotatedAfterCustomerLogin() throws Exception {
        String email = uniqueEmail();
        accountService.register(new RegistrationRequest("Test Customer", email, PASSWORD, null));
        MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        MockHttpSession session = (MockHttpSession) csrfResult.getRequest().getSession(false);
        String oldToken = csrfTokenFrom(csrfResult.getResponse());

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                .session(session)
                .header("X-CSRF-TOKEN", oldToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, PASSWORD)))
            .andExpect(status().isOk())
            .andReturn();
        MockHttpSession authenticatedSession = (MockHttpSession) login.getRequest().getSession(false);

        mockMvc.perform(put("/api/v1/account/profile")
                .session(authenticatedSession)
                .header("X-CSRF-TOKEN", oldToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"fullName":"Updated Customer","phone":"555-0101"}
                    """))
            .andExpect(status().isForbidden());

        MvcResult freshCsrf = mockMvc.perform(get("/api/v1/auth/csrf").session(authenticatedSession))
            .andExpect(status().isOk())
            .andReturn();
        mockMvc.perform(put("/api/v1/account/profile")
                .session(authenticatedSession)
                .header("X-CSRF-TOKEN", csrfTokenFrom(freshCsrf.getResponse()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"fullName":"Updated Customer","phone":"555-0101"}
                    """))
            .andExpect(status().isOk());
    }

    @Test
    void invalidEmailAndWeakPasswordAreRejected() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(registrationJson("not-an-email")))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/auth/register")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"fullName":"Test Customer","email":"%s","password":"short","phone":null}
                    """.formatted(uniqueEmail())))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registrationJson(uniqueEmail())))
            .andExpect(status().isForbidden());
    }

    @Test
    void customerLoginProfilePasswordChangeAndLogoutUseARevocableSession() throws Exception {
        String email = uniqueEmail();
        accountService.register(new RegistrationRequest("Test Customer", email, PASSWORD, null));

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(true))
            .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        MockHttpSession otherSession = loginCustomer(email);

        mockMvc.perform(get("/api/v1/account/profile").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.email").value(email));

        mockMvc.perform(get("/api/v1/account/sessions").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(post("/api/v1/account/sessions/revoke-others")
                .session(session)
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").value(1));
        mockMvc.perform(get("/api/v1/account/profile").session(otherSession))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(put("/api/v1/account/profile")
                .session(session)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"fullName":"Updated Customer","phone":"555-0101"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.fullName").value("Updated Customer"));

        mockMvc.perform(post("/api/v1/account/password")
                .session(session)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"currentPassword":"incorrect-current-password","newPassword":"A-different-long-password"}
                    """))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/account/password")
                .session(session)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"currentPassword":"%s","newPassword":"A-different-long-password"}
                    """.formatted(PASSWORD)))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/auth/logout").session(session).with(csrf()))
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/account/profile").session(session))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void branchAdminRequiresSecondFactorAndCannotCrossBranchOrKeepRevokedAccess() throws Exception {
        long assignedBranch = createBranch();
        long otherBranch = createBranch();
        long adminId = createAdmin("BRANCH_ADMIN", assignedBranch);
        String code = secondFactorService.generateRecoveryCodes(adminId).getFirst();
        MockHttpSession session = beginAdminLogin(adminId);
        mockMvc.perform(get("/api/v1/admin/branches/" + assignedBranch).session(session))
            .andExpect(status().isUnauthorized());
        finishAdminLogin(session, code);

        mockMvc.perform(get("/api/v1/admin/branches/" + assignedBranch).session(session))
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/branches/" + otherBranch).session(session))
            .andExpect(status().isForbidden());

        jdbcTemplate.update("""
            UPDATE admin_assignment
            SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP
            WHERE admin_id = ? AND branch_id = ?
            """, adminId, assignedBranch);
        mockMvc.perform(get("/api/v1/admin/branches/" + assignedBranch).session(session))
            .andExpect(status().isForbidden());

        MockHttpSession secondSession = beginAdminLogin(adminId);
        mockMvc.perform(post("/api/v1/auth/recovery/verify")
                .session(secondSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"code":"%s"}
                    """.formatted(code)))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownEmailAndWrongPasswordReturnTheSameSafeAuthenticationFailure() throws Exception {
        MvcResult unknown = mockMvc.perform(post("/api/v1/auth/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(uniqueEmail(), PASSWORD)))
            .andExpect(status().isUnauthorized())
            .andReturn();

        String email = uniqueEmail();
        accountService.register(new RegistrationRequest("Test Customer", email, PASSWORD, null));
        MvcResult incorrectPassword = mockMvc.perform(post("/api/v1/auth/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, "incorrect-password")))
            .andExpect(status().isUnauthorized())
            .andReturn();

        org.junit.jupiter.api.Assertions.assertEquals(
            unknown.getResponse().getContentAsString(),
            incorrectPassword.getResponse().getContentAsString());
    }

    @Test
    void customerCannotAccessAdministrativeRoutesAndSuperAdminCanListBranches() throws Exception {
        long branchId = createBranch();
        String customerEmail = uniqueEmail();
        accountService.register(new RegistrationRequest("Test Customer", customerEmail, PASSWORD, null));
        MockHttpSession customerSession = loginCustomer(customerEmail);
        mockMvc.perform(get("/api/v1/admin/branches/" + branchId).session(customerSession))
            .andExpect(status().isForbidden());

        long superAdminId = createAdmin("SUPER_ADMIN", null);
        String recoveryCode = secondFactorService.generateRecoveryCodes(superAdminId).getFirst();
        MockHttpSession adminSession = beginAdminLogin(superAdminId);
        finishAdminLogin(adminSession, recoveryCode);
        mockMvc.perform(get("/api/v1/admin/branches").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isNotEmpty());
    }

    private MockHttpSession loginCustomer(String email) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, PASSWORD)))
            .andExpect(status().isOk())
            .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private MockHttpSession beginAdminLogin(long adminId) throws Exception {
        String email = jdbcTemplate.queryForObject(
            "SELECT email FROM account WHERE account_id = ?", String.class, adminId);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/staff/login")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(email, PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(false))
            .andExpect(jsonPath("$.data.twoFactorRequired").value(true))
            .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void finishAdminLogin(MockHttpSession session, String code) throws Exception {
        mockMvc.perform(post("/api/v1/auth/recovery/verify")
                .session(session)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"code":"%s"}
                    """.formatted(code)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(true));
    }

    private long createAdmin(String role, Long branchId) {
        String email = uniqueEmail();
        long adminId = jdbcTemplate.queryForObject("""
            INSERT INTO account (email, email_key, password_hash, role, status)
            VALUES (?, ?, ?, ?, 'ACTIVE')
            RETURNING account_id
            """, Long.class, email, email, passwordEncoder.encode(PASSWORD), role);
        jdbcTemplate.update("""
            INSERT INTO admin (account_id, admin_type, status)
            VALUES (?, ?, 'ACTIVE')
            """, adminId, role);
        if (branchId != null) {
            jdbcTemplate.update("""
                INSERT INTO admin_assignment (admin_id, branch_id, status)
                VALUES (?, ?, 'ACTIVE')
                """, adminId, branchId);
        }
        secondFactorService.provisionAuthenticator(adminId, "JBSWY3DPEHPK3PXP");
        return adminId;
    }

    private long createBranch() {
        String suffix = UUID.randomUUID().toString();
        long cityId = jdbcTemplate.queryForObject(
            "INSERT INTO city (name) VALUES (?) RETURNING city_id",
            Long.class,
            "City " + suffix);
        return jdbcTemplate.queryForObject("""
            INSERT INTO cinema_branch (city_id, name, address)
            VALUES (?, ?, ?)
            RETURNING branch_id
            """, Long.class, cityId, "Branch " + suffix, "Address " + suffix);
    }

    private static String uniqueEmail() {
        return "identity-" + UUID.randomUUID() + "@booktix.test";
    }

    private static String registrationJson(String email) {
        return """
            {"fullName":"Test Customer","email":"%s","password":"%s","phone":null}
            """.formatted(email, PASSWORD);
    }

    private static String loginJson(String email, String password) {
        return """
            {"email":"%s","password":"%s"}
            """.formatted(email, password);
    }

    private static String csrfTokenFrom(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString().replaceAll(".*\"data\":\"([^\"]+)\".*", "$1");
    }
}
