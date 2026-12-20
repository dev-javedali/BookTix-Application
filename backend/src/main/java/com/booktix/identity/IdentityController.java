package com.booktix.identity;

import com.booktix.identity.IdentityDtos.LoginRequest;
import com.booktix.identity.IdentityDtos.LoginResult;
import com.booktix.identity.IdentityDtos.RecoveryRequest;
import com.booktix.identity.IdentityDtos.RegistrationRequest;
import com.booktix.identity.IdentityDtos.TotpRequest;
import com.booktix.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class IdentityController {

    private final AccountService accountService;
    private final AuthService authService;

    public IdentityController(AccountService accountService, AuthService authService) {
        this.accountService = accountService;
        this.authService = authService;
    }

    @GetMapping("/csrf")
    public ApiResponse<String> csrfToken(CsrfToken csrfToken) {
        return ApiResponse.ok("CSRF token issued", csrfToken.getToken());
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<IdentityDtos.AccountProfile>> register(
        @Valid @RequestBody RegistrationRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.ok("Account created", accountService.register(request)));
    }

    @PostMapping({"/login", "/staff/login"})
    public ApiResponse<LoginResult> login(
        @Valid @RequestBody LoginRequest request,
        HttpServletRequest servletRequest,
        HttpServletResponse servletResponse
    ) {
        return ApiResponse.ok("Sign-in request processed",
            authService.login(request.email(), request.password(), servletRequest.getRequestURI().endsWith("/staff/login"), servletRequest, servletResponse));
    }

    @PostMapping("/totp/verify")
    public ApiResponse<LoginResult> verifyTotp(
        @Valid @RequestBody TotpRequest request,
        HttpServletRequest servletRequest,
        HttpServletResponse servletResponse
    ) {
        return ApiResponse.ok("Administrator authenticated",
            authService.verifyTotp(request.code(), servletRequest, servletResponse));
    }

    @PostMapping("/recovery/verify")
    public ApiResponse<LoginResult> verifyRecoveryCode(
        @Valid @RequestBody RecoveryRequest request,
        HttpServletRequest servletRequest,
        HttpServletResponse servletResponse
    ) {
        return ApiResponse.ok("Administrator authenticated",
            authService.verifyRecoveryCode(request.code(), servletRequest, servletResponse));
    }

    @GetMapping("/me")
    public ApiResponse<IdentityDtos.AccountProfile> currentAccount(
        @AuthenticationPrincipal AccountPrincipal principal
    ) {
        return ApiResponse.ok("Current account", accountService.getProfile(principal.accountId()));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request) {
        authService.logout(request);
        return ApiResponse.ok("Signed out", null);
    }
}
