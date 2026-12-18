package com.booktix.admin;

import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/operations")
public class OperationsController {
    private final OperationsService operations;

    public OperationsController(OperationsService operations) {
        this.operations = operations;
    }

    record MaintenanceChange(boolean enabled, @Size(max=500) String message) {}

    @GetMapping("/dashboard")
    public ApiResponse<Map<String, Object>> dashboard(
        @AuthenticationPrincipal AccountPrincipal actor) {
        return ApiResponse.ok("Platform operations dashboard", operations.dashboard(actor));
    }

    @GetMapping("/branches/{branchId}/reports")
    public ApiResponse<Map<String, Object>> branchReport(
        @PathVariable long branchId,
        @AuthenticationPrincipal AccountPrincipal actor) {
        return ApiResponse.ok("Branch operations report", operations.branchReport(actor, branchId));
    }

    @GetMapping("/audit")
    public ApiResponse<List<Map<String, Object>>> audit(
        @AuthenticationPrincipal AccountPrincipal actor,
        @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok("Audit history", operations.audit(actor, limit));
    }

    @GetMapping("/service-health")
    public ApiResponse<Map<String, Object>> serviceHealth(
        @AuthenticationPrincipal AccountPrincipal actor) {
        return ApiResponse.ok("Service health", operations.backupStatus(actor));
    }

    @PostMapping("/maintenance")
    public ApiResponse<Map<String, Object>> maintenance(
        @AuthenticationPrincipal AccountPrincipal actor,
        @Valid @RequestBody MaintenanceChange change) {
        return ApiResponse.ok("Maintenance status updated",
            operations.setMaintenance(actor, change.enabled(), change.message()));
    }
}
