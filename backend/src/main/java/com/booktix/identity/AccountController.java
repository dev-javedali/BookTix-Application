package com.booktix.identity;

import com.booktix.identity.IdentityDtos.AccountProfile;
import com.booktix.identity.IdentityDtos.PasswordChangeRequest;
import com.booktix.identity.IdentityDtos.ProfileUpdateRequest;
import com.booktix.identity.IdentityDtos.SessionInfo;
import com.booktix.security.AccountPrincipal;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/account")
public class AccountController {

    private final AccountService accountService;
    private final SessionService sessionService;

    public AccountController(AccountService accountService, SessionService sessionService) {
        this.accountService = accountService;
        this.sessionService = sessionService;
    }

    @GetMapping("/profile")
    public ApiResponse<AccountProfile> profile(@AuthenticationPrincipal AccountPrincipal principal) {
        return ApiResponse.ok("Customer profile", accountService.getProfile(principal.accountId()));
    }

    @PutMapping("/profile")
    public ApiResponse<AccountProfile> updateProfile(
        @AuthenticationPrincipal AccountPrincipal principal,
        @Valid @RequestBody ProfileUpdateRequest request
    ) {
        return ApiResponse.ok("Profile updated",
            accountService.updateProfile(principal.accountId(), request));
    }

    @PostMapping("/password")
    public ApiResponse<Void> changePassword(
        @AuthenticationPrincipal AccountPrincipal principal,
        @Valid @RequestBody PasswordChangeRequest request,
        HttpSession session
    ) {
        accountService.changePassword(principal, request, session);
        return ApiResponse.ok("Password changed", null);
    }

    @GetMapping("/sessions")
    public ApiResponse<List<SessionInfo>> sessions(
        @AuthenticationPrincipal AccountPrincipal principal,
        HttpSession session
    ) {
        Long currentId = sessionService.currentSessionId(session);
        return ApiResponse.ok("Active sessions",
            sessionService.list(principal.accountId(), currentId == null ? -1 : currentId));
    }

    @PostMapping("/sessions/revoke-others")
    public ApiResponse<Integer> revokeOtherSessions(
        @AuthenticationPrincipal AccountPrincipal principal,
        HttpSession session
    ) {
        Long currentId = sessionService.currentSessionId(session);
        if (currentId == null) {
            throw new IllegalStateException("Current session metadata is unavailable");
        }
        int revoked = sessionService.revokeOthers(principal.accountId(), currentId);
        return ApiResponse.ok("Other sessions revoked", revoked);
    }
}
