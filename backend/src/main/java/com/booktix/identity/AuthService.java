package com.booktix.identity;

import com.booktix.identity.IdentityDtos.AccountProfile;
import com.booktix.identity.IdentityDtos.LoginResult;
import com.booktix.security.AccountPrincipal;
import com.booktix.security.AccountUserDetailsService;
import com.booktix.security.AdminSecondFactorService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final String PENDING_ADMIN_ACCOUNT = "BOOKTIX_PENDING_ADMIN_ACCOUNT";
    private static final String PENDING_ADMIN_ATTEMPTS = "BOOKTIX_PENDING_ADMIN_ATTEMPTS";
    private static final int MAX_SECOND_FACTOR_ATTEMPTS = 5;

    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final org.springframework.security.crypto.password.PasswordEncoder encoder;
    private final AuthenticationManager authenticationManager;
    private final AccountUserDetailsService userDetailsService;
    private final AccountService accountService;
    private final SessionService sessionService;
    private final AdminSecondFactorService secondFactorService;
    private final CsrfTokenRepository csrfTokenRepository;
    private final boolean portfolioDemoEnabled;
    private final boolean portfolioDemoRequire2fa;

    public AuthService(
        org.springframework.jdbc.core.JdbcTemplate db,
        org.springframework.security.crypto.password.PasswordEncoder encoder,
        AuthenticationManager authenticationManager,
        AccountUserDetailsService userDetailsService,
        AccountService accountService,
        SessionService sessionService,
        AdminSecondFactorService secondFactorService,
        CsrfTokenRepository csrfTokenRepository,
        @Value("${booktix.portfolio-demo.enabled:false}") boolean portfolioDemoEnabled,
        @Value("${booktix.portfolio-demo.require-2fa:true}") boolean portfolioDemoRequire2fa
    ) {
        this.db = db;
        this.encoder = encoder;
        this.authenticationManager = authenticationManager;
        this.userDetailsService = userDetailsService;
        this.accountService = accountService;
        this.sessionService = sessionService;
        this.secondFactorService = secondFactorService;
        this.csrfTokenRepository = csrfTokenRepository;
        this.portfolioDemoEnabled = portfolioDemoEnabled;
        this.portfolioDemoRequire2fa = portfolioDemoRequire2fa;
    }

    public LoginResult login(
        String email,
        String password, boolean staff,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new InvalidCredentialsException();
        }
        String key = email.trim().toLowerCase(Locale.ROOT);
        if (Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM account WHERE email_key=? AND failed_logins>=5
              AND failure_window > now()-interval '15 minutes')
            """, Boolean.class, key))) throw new InvalidCredentialsException();
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                    email.trim().toLowerCase(Locale.ROOT),
                    password));
        } catch (org.springframework.security.core.AuthenticationException ex) {
            db.update("""
                UPDATE account SET failed_logins=CASE WHEN failure_window>now()-interval '15 minutes'
                    THEN failed_logins+1 ELSE 1 END,
                  failure_window=CASE WHEN failure_window>now()-interval '15 minutes' THEN failure_window ELSE now() END
                WHERE email_key=? AND status='ACTIVE'
                """, key);
            throw new InvalidCredentialsException();
        }

        AccountPrincipal principal = (AccountPrincipal) authentication.getPrincipal();
        if (staff == "CUSTOMER".equals(principal.role())) throw new InvalidCredentialsException();
        String previous = principal.passwordHash();
        String upgraded = encoder.upgradeEncoding(previous) ? encoder.encode(password) : previous;
        if (db.update("""
            UPDATE account SET failed_logins=0,failure_window=NULL,password_hash=?
            WHERE account_id=? AND password_hash=? AND status='ACTIVE'
            """, upgraded, principal.accountId(), previous) != 1) throw new InvalidCredentialsException();
        if ("CUSTOMER".equals(principal.role()) || mayUsePasswordOnlyDemoLogin(principal)) {
            return completeLogin(principal, authentication, request, response);
        }

        if (!secondFactorService.hasEnabledAuthenticator(principal.accountId())) {
            throw new AdminAuthenticatorNotConfiguredException();
        }
        HttpSession session = request.getSession(true);
        sessionService.revokeCurrent(session);
        session.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        session.removeAttribute(SessionService.SESSION_RECORD_ID);
        request.changeSessionId();
        csrfTokenRepository.saveToken(null, request, response);
        session.setMaxInactiveInterval(5 * 60);
        session.setAttribute(PENDING_ADMIN_ACCOUNT, principal.accountId());
        session.setAttribute(PENDING_ADMIN_ATTEMPTS, 0);
        SecurityContextHolder.clearContext();
        return new LoginResult(false, true, null);
    }

    // This exception to staff MFA is opt-in and limited to the provisioned portfolio identities.
    // An arbitrary account (including one using the demo domain) cannot qualify.
    private boolean mayUsePasswordOnlyDemoLogin(AccountPrincipal principal) {
        if (!portfolioDemoEnabled || portfolioDemoRequire2fa) return false;
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM account a JOIN admin d USING (account_id)
              WHERE a.account_id = ? AND a.status = 'ACTIVE' AND d.status = 'ACTIVE'
                AND d.demo_identity AND d.admin_type = a.role
                AND ((a.email_key = 'superadmin@booktix.demo' AND a.role = 'SUPER_ADMIN')
                  OR (a.email_key IN ('karachi.admin@booktix.demo', 'lahore.admin@booktix.demo',
                                     'islamabad.admin@booktix.demo') AND a.role = 'BRANCH_ADMIN')))
            """, Boolean.class, principal.accountId()));
    }

    public LoginResult verifyTotp(
        String code,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        long adminId = pendingAdminId(request.getSession(false));
        AccountPrincipal principal = activeAdminPrincipal(adminId);
        if (!secondFactorService.verifyTotp(adminId, code)) {
            recordFailedSecondFactor(request.getSession(false));
            throw new InvalidSecondFactorException();
        }
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            principal.getAuthorities());
        return completeLogin(principal, authentication, request, response);
    }

    @Transactional
    public LoginResult verifyRecoveryCode(
        String code,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        long adminId = pendingAdminId(request.getSession(false));
        AccountPrincipal principal = activeAdminPrincipal(adminId);
        if (!secondFactorService.consumeRecoveryCode(adminId, code)) {
            recordFailedSecondFactor(request.getSession(false));
            throw new InvalidSecondFactorException();
        }
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            principal.getAuthorities());
        return completeLogin(principal, authentication, request, response);
    }

    public void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            sessionService.revokeCurrent(session);
            SecurityContextHolder.clearContext();
            session.invalidate();
        }
    }

    private LoginResult completeLogin(
        AccountPrincipal principal,
        Authentication authentication,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        HttpSession session = request.getSession(true);
        sessionService.revokeCurrent(session);
        session.removeAttribute(PENDING_ADMIN_ACCOUNT);
        session.removeAttribute(PENDING_ADMIN_ATTEMPTS);
        request.changeSessionId();
        csrfTokenRepository.saveToken(null, request, response);
        sessionService.create(principal.accountId(), request, session);

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        AccountProfile profile = accountService.getProfile(principal.accountId());
        return new LoginResult(true, false, profile);
    }

    private AccountPrincipal activeAdminPrincipal(long accountId) {
        AccountPrincipal principal;
        try {
            principal = userDetailsService.loadByAccountId(accountId);
        } catch (org.springframework.security.core.userdetails.UsernameNotFoundException ex) {
            throw new InvalidSecondFactorException();
        }
        if ("CUSTOMER".equals(principal.role())) {
            throw new InvalidSecondFactorException();
        }
        return principal;
    }

    private long pendingAdminId(HttpSession session) {
        if (session == null) {
            throw new PendingAdminLoginException();
        }
        Object pendingId = session.getAttribute(PENDING_ADMIN_ACCOUNT);
        Object attempts = session.getAttribute(PENDING_ADMIN_ATTEMPTS);
        if (!(pendingId instanceof Long accountId)
            || !(attempts instanceof Integer attemptCount)
            || attemptCount >= MAX_SECOND_FACTOR_ATTEMPTS) {
            session.removeAttribute(PENDING_ADMIN_ACCOUNT);
            session.removeAttribute(PENDING_ADMIN_ATTEMPTS);
            throw new PendingAdminLoginException();
        }
        return accountId;
    }

    private void recordFailedSecondFactor(HttpSession session) {
        int attempts = (int) session.getAttribute(PENDING_ADMIN_ATTEMPTS) + 1;
        if (attempts >= MAX_SECOND_FACTOR_ATTEMPTS) {
            session.removeAttribute(PENDING_ADMIN_ACCOUNT);
            session.removeAttribute(PENDING_ADMIN_ATTEMPTS);
        } else {
            session.setAttribute(PENDING_ADMIN_ATTEMPTS, attempts);
        }
    }
}
