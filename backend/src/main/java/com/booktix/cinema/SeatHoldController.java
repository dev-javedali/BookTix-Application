package com.booktix.cinema;

import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class SeatHoldController {
    @org.springframework.beans.factory.annotation.Value("${booktix.require-verified-email:true}")
    private boolean requireVerification;
    private final com.booktix.identity.AccountService accounts;
    private final SeatHoldService holds;
    public SeatHoldController(SeatHoldService holds, com.booktix.identity.AccountService accounts) { this.holds=holds; this.accounts=accounts; }

    @GetMapping("/showtimes/{id}/seats")
    public ApiResponse<?> seats(@PathVariable long id) {
        return ApiResponse.ok("Screening inventory",holds.seats(id));
    }

    @PostMapping("/showtimes/{id}/holds")
    public ApiResponse<SeatHoldService.HoldResult> create(@PathVariable long id,
            @AuthenticationPrincipal AccountPrincipal principal,@Valid @RequestBody CreateHoldRequest request) {
        if (principal==null || !"CUSTOMER".equals(principal.role()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer account required.");
        if (requireVerification && !accounts.getProfile(principal.accountId()).emailVerified())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Verify your email under Account before booking.");
        return ApiResponse.ok("Seats held temporarily",holds.create(principal.accountId(),id,request.seatIds()));
    }

    @PutMapping("/holds/{id}")
    public ApiResponse<SeatHoldService.HoldResult> replace(@PathVariable long id,
            @AuthenticationPrincipal AccountPrincipal principal,@Valid @RequestBody CreateHoldRequest request) {
        if (principal==null || !"CUSTOMER".equals(principal.role()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer account required.");
        var result=holds.replace(principal.accountId(),id,request.seatIds());
        if (result.expired())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"The seat hold has expired or the show has started.");
        return ApiResponse.ok("Held seats updated",result);
    }

    @DeleteMapping("/holds/{id}")
    public ApiResponse<Void> release(@PathVariable long id,@AuthenticationPrincipal AccountPrincipal principal) {
        if (principal==null || !"CUSTOMER".equals(principal.role()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer account required.");
        boolean expired=holds.release(principal.accountId(),id);
        return ApiResponse.ok(expired ? "Seat hold had expired and was cleared" : "Seat hold released",null);
    }

    public record CreateHoldRequest(@NotEmpty @Size(max=12) List<@NotNull @Positive Long> seatIds) {}
}
