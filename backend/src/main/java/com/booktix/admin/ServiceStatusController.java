package com.booktix.admin;

import com.booktix.identity.ApiResponse;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/service-status")
public class ServiceStatusController {
    private final OperationsService operations;

    public ServiceStatusController(OperationsService operations) {
        this.operations = operations;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.ok("BookTix service status", operations.serviceStatus());
    }
}
