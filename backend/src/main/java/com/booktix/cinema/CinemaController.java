package com.booktix.cinema;

import com.booktix.identity.ApiError;
import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/cinema")
public class CinemaController {
    private final CinemaService service;

    CinemaController(CinemaService service) {
        this.service = service;
    }

    record City(@NotBlank @Size(max = 120) String name) {}

    record Branch(
            @Positive long city,
            @NotBlank @Size(max = 150) String name,
            @NotBlank @Size(max = 500) String address,
            @NotNull Boolean active) {}

    record Screen(@NotBlank @Size(max = 100) String name) {}

    record Seat(@NotBlank @Size(max = 20) String label, @NotBlank @Size(max = 30) String type) {}

    record Film(@NotBlank @Size(max = 4000) String description, Boolean enabled) {
        Film(String description) { this(description,null); }
    }

    record Show(
            @Positive long movie,
            @NotNull OffsetDateTime start,
            @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal price,
            @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal premiumPrice,
            @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal vipPrice) {
        Show(long movie,OffsetDateTime start,BigDecimal price) { this(movie,start,price,null,null); }
    }

    record Cutoffs(
            @NotNull @Positive Integer cancellation, @NotNull @PositiveOrZero Integer transfer) {}

    @GetMapping
    public ApiResponse<?> overview(@AuthenticationPrincipal AccountPrincipal actor) {
        return ApiResponse.ok("Cinema access", service.overview(actor));
    }

    @GetMapping("/{branch}")
    public ApiResponse<?> details(
            @AuthenticationPrincipal AccountPrincipal actor, @PathVariable long branch) {
        return ApiResponse.ok("Branch operations", service.details(actor, branch));
    }

    @PostMapping("/cities")
    public ApiResponse<?> city(
            @AuthenticationPrincipal AccountPrincipal actor, @Valid @RequestBody City input) {
        return saved(service.city(actor, input));
    }

    @PostMapping("/branches")
    public ApiResponse<?> create(
            @AuthenticationPrincipal AccountPrincipal actor, @Valid @RequestBody Branch input) {
        return saved(service.create(actor, input));
    }

    @PutMapping("/{branch}")
    public ApiResponse<?> edit(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @Valid @RequestBody Branch input) {
        return saved(service.edit(actor, branch, revision, input));
    }

    @PutMapping("/{branch}/staff/{admin}")
    public ApiResponse<?> staff(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long admin,
            @RequestParam boolean assigned) {
        return saved(service.staff(actor, branch, revision, admin, assigned));
    }

    @PutMapping("/{branch}/staff/{admin}/move")
    public ApiResponse<?> move(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long admin,
            @RequestParam long destination,
            @RequestParam long destinationRevision) {
        return saved(
                service.move(actor, branch, revision, admin, destination, destinationRevision));
    }

    @PutMapping("/{branch}/movies/{movie}")
    public ApiResponse<?> film(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long movie,
            @Valid @RequestBody Film input) {
        return saved(service.film(actor, branch, revision, movie, input));
    }

    @PostMapping("/{branch}/screens")
    public ApiResponse<?> screen(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @Valid @RequestBody Screen input) {
        return saved(service.screen(actor, branch, revision, null, input));
    }

    @PutMapping("/{branch}/screens/{screen}")
    public ApiResponse<?> rename(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long screen,
            @Valid @RequestBody Screen input) {
        return saved(service.screen(actor, branch, revision, screen, input));
    }

    @PostMapping("/{branch}/screens/{screen}/seats")
    public ApiResponse<?> seat(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long screen,
            @Valid @RequestBody Seat input) {
        return saved(service.seat(actor, branch, revision, screen, input));
    }

    @PutMapping("/{branch}/seats/{seat}")
    public ApiResponse<?> availability(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long seat,
            @RequestParam boolean blocked) {
        return saved(service.availability(actor, branch, revision, seat, blocked));
    }

    @PostMapping("/{branch}/screens/{screen}/shows")
    public ApiResponse<?> schedule(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long screen,
            @Valid @RequestBody Show input) {
        return saved(service.show(actor, branch, revision, screen, null, input));
    }

    @PutMapping("/{branch}/screens/{screen}/shows/{show}")
    public ApiResponse<?> reschedule(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable long screen,
            @PathVariable long show,
            @Valid @RequestBody Show input) {
        return saved(service.show(actor, branch, revision, screen, show, input));
    }

    @PostMapping("/{branch}/policies")
    public ApiResponse<?> propose(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @Valid @RequestBody Cutoffs input) {
        return saved(service.propose(actor, branch, revision, input));
    }

    @PutMapping("/{branch}/policies/{version}")
    public ApiResponse<?> decide(
            @AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable long branch,
            @RequestParam long revision,
            @PathVariable int version,
            @RequestParam boolean approve) {
        return saved(service.decide(actor, branch, revision, version, approve));
    }

    private ApiResponse<?> saved(long id) {
        return ApiResponse.ok("Saved", Map.of("id", id));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
                .body(new ApiError(false, e.getReason(), List.of()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ApiError> conflict() {
        return ResponseEntity.status(409)
                .body(
                        new ApiError(
                                false,
                                "Check for a duplicate entry or overlapping screening.",
                                List.of()));
    }
}
