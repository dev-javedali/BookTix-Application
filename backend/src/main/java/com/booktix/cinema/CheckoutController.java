package com.booktix.cinema;

import com.booktix.identity.ApiError;
import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/holds/{id}/checkout")
public class CheckoutController {
    private final CheckoutService checkout;

    CheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    public enum Simulation { APPROVE, DECLINE }
    public record Attempt(@Positive long branchId, @NotNull Simulation simulation) {}

    @PostMapping
    public ApiResponse<CheckoutService.Result> pay(
            @AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Attempt attempt) {
        var result = checkout.pay(actor.accountId(), id, key, attempt);
        return ApiResponse.ok(result.bookingId() == null ? "Simulated payment declined" : "Booking confirmed", result);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(new ApiError(false, e.getReason(), List.of()));
    }
}
