package com.booktix.cinema;

import com.booktix.identity.ApiError;
import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class TicketController {
    private final TicketService tickets;

    TicketController(TicketService tickets) {
        this.tickets = tickets;
    }

    @GetMapping("/account/bookings")
    public ApiResponse<List<TicketService.Pass>> history(@AuthenticationPrincipal AccountPrincipal actor) {
        return ApiResponse.ok("Booking history", tickets.history(actor.accountId(), 0));
    }

    @GetMapping("/account/bookings/seats/{seat}/qr")
    public ResponseEntity<byte[]> qr(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long seat) throws IOException {
        var pass = tickets.open(actor.accountId(), seat);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(TicketRenderer.png(tickets.reference(pass.seatId())));
    }

    @GetMapping("/account/bookings/seats/{seat}/pdf")
    public ResponseEntity<byte[]> pdf(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long seat) throws IOException {
        var pass = tickets.open(actor.accountId(), seat);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
                .header("Content-Disposition", "attachment; filename=BookTix-" + seat + ".pdf")
                .body(TicketRenderer.pdf(pass, tickets.reference(seat)));
    }

    @GetMapping("/admin/admission/branches/{branch}")
    public ApiResponse<List<TicketService.Screening>> screenings(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch) {
        return ApiResponse.ok("Screenings", tickets.screenings(actor.accountId(), branch));
    }

    public record Scan(@NotBlank @Size(max=256) String code) {}

    @PostMapping("/admin/admission/{show}")
    public ApiResponse<TicketService.Decision> scan(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long show, @Valid @RequestBody Scan scan) {
        var decision = tickets.admit(actor.accountId(), show, scan.code());
        return ApiResponse.ok(decision.accepted() ? "Entry accepted" : "Entry denied", decision);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(new ApiError(false, e.getReason(), List.of()));
    }
}
