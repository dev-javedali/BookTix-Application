package com.booktix.identity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

public final class IdentityDtos {

    private IdentityDtos() {
    }

    public record RegistrationRequest(
        @NotBlank @Size(max = 150) String fullName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(min = 12, max = 72) String password,
        @Size(max = 30) String phone
    ) {
        public RegistrationRequest {
            if (email != null) {
                email = email.trim();
            }
        }
    }

    public record LoginRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 72) String password
    ) {
        public LoginRequest {
            if (email != null) {
                email = email.trim();
            }
        }
    }

    public record TotpRequest(@NotBlank @Size(min = 6, max = 6) String code) {
    }

    public record RecoveryRequest(@NotBlank @Size(max = 64) String code) {
    }

    public record ProfileUpdateRequest(
        @NotBlank @Size(max = 150) String fullName,
        @Size(max = 30) String phone
    ) {
    }

    public record PasswordChangeRequest(
        @NotBlank @Size(max = 72) String currentPassword,
        @NotBlank @Size(min = 12, max = 72) String newPassword
    ) {
    }

    public record AccountProfile(
        long accountId,
        String email,
        String role,
        String fullName,
        String phone, boolean emailVerified
    ) {
    }

    public record LoginResult(
        boolean authenticated,
        boolean twoFactorRequired,
        AccountProfile account
    ) {
    }

    public record SessionInfo(
        long sessionId,
        OffsetDateTime loginAt,
        OffsetDateTime lastActivityAt,
        OffsetDateTime expiresAt,
        String device,
        String browser,
        String approximateLocation,
        boolean current
    ) {
    }

    public record BranchInfo(long branchId, String name, String address, String status) {
    }

    public record RecoveryCodes(List<String> codes) {
    }
}
