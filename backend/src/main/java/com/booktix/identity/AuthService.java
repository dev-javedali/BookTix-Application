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

    private final AuthenticationManager authenticationManager;
    private final AccountUserDetailsService userDetailsService;
    private final AccountService accountService;
    private final SessionService sessionService;
    private final AdminSecondFactorService secondFactorService;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthService(
        AuthenticationManager authenticationManager,
        AccountUserDetailsService userDetailsService,
        AccountService accountService,
        SessionService sessionService,
        AdminSecondFactorService secondFactorService,
        CsrfTokenRepository csrfTokenRepository
    ) {
        this.authenticationManager = authenticationManager;
        this.userDetailsService = userDetailsService;
        this.accountService = accountService;
        this.sessionService = sessionService;
        this.secondFactorService = secondFactorService;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    public LoginResult login(
        String email,
        String password,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new InvalidCredentialsException();
        }
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                    email.trim().toLowerCase(Locale.ROOT),
                    password));
        } catch (org.springframework.security.core.AuthenticationException ex) {
            throw new InvalidCredentialsException();
        }

        AccountPrincipal principal = (AccountPrincipal) authentication.getPrincipal();
        if ("CUSTOMER".equals(principal.role())) {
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
