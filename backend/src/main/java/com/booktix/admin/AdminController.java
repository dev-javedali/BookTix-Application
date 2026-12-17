package com.booktix.admin;

import com.booktix.identity.ApiResponse;
import com.booktix.identity.IdentityDtos.BranchInfo;
import com.booktix.identity.IdentityDtos.RecoveryCodes;
import com.booktix.security.AccountPrincipal;
import com.booktix.security.AdminSecondFactorService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final AdminAuthorizationService authorizationService;
    private final AdminSecondFactorService secondFactorService;

    public AdminController(
        AdminAuthorizationService authorizationService,
        AdminSecondFactorService secondFactorService
    ) {
        this.authorizationService = authorizationService;
        this.secondFactorService = secondFactorService;
    }

    @GetMapping("/branches")
    public ApiResponse<List<BranchInfo>> branches(
        @AuthenticationPrincipal AccountPrincipal principal
    ) {
        return ApiResponse.ok("Branches", authorizationService.allBranches(principal));
    }

    @GetMapping("/branches/{branchId}")
    public ApiResponse<BranchInfo> branch(
        @PathVariable long branchId,
        @AuthenticationPrincipal AccountPrincipal principal
    ) {
        return ApiResponse.ok("Branch", authorizationService.branch(branchId, principal));
    }

    @PostMapping("/recovery-codes")
    public ApiResponse<RecoveryCodes> recoveryCodes(
        @AuthenticationPrincipal AccountPrincipal principal
    ) {
        return ApiResponse.ok("Store these recovery codes securely; they will not be shown again",
            new RecoveryCodes(secondFactorService.generateRecoveryCodes(principal.accountId())));
    }
}
