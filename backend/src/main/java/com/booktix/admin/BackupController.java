package com.booktix.admin;

import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/operations/backups")
public class BackupController {
    private final BackupService backups;

    public BackupController(BackupService backups) {
        this.backups = backups;
    }

    @PostMapping("/pre-migration")
    public ApiResponse<Map<String, Object>> preMigration(
            @AuthenticationPrincipal AccountPrincipal actor) {
        if (actor == null || !"SUPER_ADMIN".equals(actor.role())) {
            throw new AccessDeniedException("Super Admin role is required");
        }
        long backupId = backups.createBackup("PRE_MIGRATION");
        return ApiResponse.ok("Pre-migration backup verified", Map.of("backupId", backupId));
    }

    @PostMapping("/run")
    public ApiResponse<Map<String, Object>> run(
            @AuthenticationPrincipal AccountPrincipal actor) {
        if (actor == null || !"SUPER_ADMIN".equals(actor.role())) {
            throw new AccessDeniedException("Super Admin role is required");
        }
        long backupId = backups.createBackup("MANUAL");
        return ApiResponse.ok("Backup verified", Map.of("backupId", backupId));
    }
}
