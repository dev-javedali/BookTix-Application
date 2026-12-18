package com.booktix.cinema;

import com.booktix.identity.ApiError;
import com.booktix.identity.ApiResponse;
import com.booktix.security.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.booktix.cinema.BookingChanges.check;

@RestController
@RequestMapping("/api/v1")
@Transactional
public class AftercareController {
    private final BookingChanges changes;
    private final CinemaService cinema;
    private final JdbcTemplate db;

    AftercareController(BookingChanges changes,CinemaService cinema,JdbcTemplate db) {
        this.changes=changes;
        this.cinema=cinema;
        this.db=db;
    }

    record Cancellation(@Positive long policy) {}
    record Reason(@NotBlank @Size(max=1000) String reason) {}
    record Move(@Positive long show,@NotBlank @Size(max=1000) String reason) {}
    record Decision(@NotNull Boolean approve,@Size(max=1000) String reason) {}
    record Settlement(@NotEmpty @Size(max=12) List<@NotNull @Positive Long> seats,
                      @NotNull @DecimalMin("0") @Digits(integer=10,fraction=2) BigDecimal total,@NotNull Boolean pay) {}
    record Question(@Positive long branch,@Positive Long booking,@NotBlank @Size(max=160) String subject,
                    @NotBlank @Size(max=4000) String message) {}
    record Reply(@NotBlank @Size(max=4000) String message,@Pattern(regexp="OPEN|DETAILS_REQUESTED|RESOLVED") String status) {}
    record Review(@Min(1) @Max(5) int rating,@Size(max=2000) String comment) {}
    record Moderation(@NotNull Boolean hidden,@NotBlank @Size(max=1000) String reason) {}

    @GetMapping("/account/activity")
    public ApiResponse<?> activity(@AuthenticationPrincipal AccountPrincipal actor) {
        long id=actor.accountId();
        return ApiResponse.ok("Account activity",Map.of(
                "terms",changes.terms(id),"transfers",changes.transfers(id,null),
                "ledger",db.queryForList("""
                    SELECT l.booking_id,coalesce(b.root_booking_id,b.booking_id) AS root,l.kind,l.amount,l.created_at
                    FROM ledger_entry l JOIN booking b USING(booking_id) WHERE b.customer_id=? ORDER BY l.entry_id
                    """,id),
                "notices",db.queryForList("""
                    SELECT notice_id,event_type,payload->>'message' AS message,created_at,read_at IS NOT NULL AS seen
                    FROM notification WHERE customer_id=? ORDER BY notice_id DESC
                    """,id),
                "threads",threads(id,null,false),
                "branches",db.queryForList("""
                    SELECT h.branch_id,h.name,c.name AS city FROM cinema_branch h JOIN city c USING(city_id)
                    WHERE h.status='ACTIVE' ORDER BY c.name,h.name
                    """),
                "bookings",db.queryForList("SELECT booking_id,branch_id FROM booking_terms WHERE customer_id=? ORDER BY booking_id DESC",id)));
    }

    @PostMapping("/account/notices/{id}/read")
    public ApiResponse<?> read(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id) {
        check(db.update("UPDATE notification SET read_at=coalesce(read_at,now()) WHERE notice_id=? AND customer_id=?",
                id,actor.accountId())==1,"Notification unavailable.");
        return ApiResponse.ok("Read",id);
    }

    @PostMapping("/account/bookings/{id}/cancel")
    public ApiResponse<?> cancel(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                 @Valid @RequestBody Cancellation input) {
        changes.cancel(actor.accountId(),id,input.policy);
        return ApiResponse.ok("Booking cancelled",id);
    }

    @PostMapping("/admin/branches/{branch}/shows/{id}/cancel")
    public ApiResponse<?> cancelShow(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long branch,
                                     @PathVariable long id,@Valid @RequestBody Reason input) {
        changes.cancelShow(actor,branch,id,input.reason);
        return ApiResponse.ok("Show cancelled",id);
    }

    @GetMapping("/account/bookings/{id}/destinations")
    public ApiResponse<?> destinations(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id) {
        return ApiResponse.ok("Destination screenings",changes.destinations(actor.accountId(),id));
    }

    @PostMapping("/account/bookings/{id}/transfers")
    public ApiResponse<?> request(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                  @Valid @RequestBody Move input) {
        return ApiResponse.ok("Transfer requested",changes.request(actor.accountId(),id,input.show,input.reason));
    }

    @PostMapping("/admin/branches/{branch}/transfers/{id}")
    public ApiResponse<?> decide(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long branch,
                                 @PathVariable long id,@Valid @RequestBody Decision input) {
        changes.decide(actor,branch,id,input.approve,input.reason);
        return ApiResponse.ok("Decision recorded",id);
    }

    @PostMapping("/account/transfers/{id}/complete")
    public ApiResponse<?> complete(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                   @Valid @RequestBody Settlement input) {
        return ApiResponse.ok("Transfer complete",changes.complete(actor.accountId(),id,input.seats,input.total,input.pay));
    }

    @GetMapping("/admin/branches/{branch}/activity")
    public ApiResponse<?> branch(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long branch) {
        changes.staff(actor,branch);
        return ApiResponse.ok("Branch activity",Map.of("threads",threads(null,branch,false),
                "transfers",changes.transfers(null,branch)));
    }

    private List<Map<String,Object>> threads(Long customer,Long branch,boolean global) {
        return db.queryForList("""
                SELECT t.support_id,t.branch_id,t.booking_id,t.subject,t.status,h.name AS branch,c.name AS city,
                    r.reply_id,r.message,r.sent_at,a.role
                FROM support_ticket t JOIN cinema_branch h USING(branch_id) JOIN city c USING(city_id)
                LEFT JOIN support_reply r USING(support_id) LEFT JOIN account a ON a.account_id=r.author_id
                WHERE ? OR t.customer_id=? OR t.branch_id=? ORDER BY t.support_id DESC,r.reply_id
                """,global,customer,branch);
    }

    @PostMapping("/account/support")
    public ApiResponse<?> support(@AuthenticationPrincipal AccountPrincipal actor,@Valid @RequestBody Question input) {
        if (input.booking!=null) check(!db.queryForList("""
                SELECT 1 FROM booking_terms WHERE booking_id=? AND customer_id=? AND branch_id=?
                """,input.booking,actor.accountId(),input.branch).isEmpty(),"Select your own booking at this branch.");
        check(!db.queryForList("SELECT 1 FROM cinema_branch WHERE branch_id=? AND status='ACTIVE'",input.branch).isEmpty(),
                "Branch unavailable.");
        long id=db.queryForObject("""
                INSERT INTO support_ticket(customer_id,branch_id,booking_id,subject) VALUES (?,?,?,?) RETURNING support_id
                """,Long.class,actor.accountId(),input.branch,input.booking,input.subject);
        message(actor,id,input.message);
        changes.notice(actor.accountId(),"SUPPORT_OPEN","Support #"+id+" opened. "+input.subject);
        return ApiResponse.ok("Request opened",id);
    }

    private void message(AccountPrincipal actor,long id,String text) {
        db.update("INSERT INTO support_reply(support_id,author_id,message) VALUES (?,?,?)",id,actor.accountId(),text);
    }

    @PostMapping("/account/support/{id}/replies")
    public ApiResponse<?> reply(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                @Valid @RequestBody Reply input) {
        check(db.update("""
                UPDATE support_ticket SET status='OPEN' WHERE support_id=? AND customer_id=? AND status<>'RESOLVED'
                """,id,actor.accountId())==1,"Thread unavailable or resolved.");
        message(actor,id,input.message);
        return ApiResponse.ok("Reply saved",id);
    }

    @PostMapping("/admin/branches/{branch}/support/{id}/replies")
    public ApiResponse<?> respond(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long branch,
                                  @PathVariable long id,@Valid @RequestBody Reply input) {
        changes.staff(actor,branch);
        check(input.status!=null,"Choose a thread status.");
        var customers=db.queryForList("""
                UPDATE support_ticket SET status=? WHERE support_id=? AND branch_id=? AND status<>'RESOLVED'
                RETURNING customer_id
                """,Long.class,input.status,id,branch);
        check(!customers.isEmpty(),"Thread unavailable or resolved.");
        message(actor,id,input.message);
        changes.notice(customers.getFirst(),"SUPPORT_REPLY","Support #"+id+" · "+input.status+" · "+input.message);
        cinema.audit(actor,"SUPPORT_"+input.status,"SUPPORT",id);
        return ApiResponse.ok("Response saved",id);
    }

    @PostMapping("/account/bookings/{id}/reviews")
    public ApiResponse<?> review(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                 @Valid @RequestBody Review input) {
        var reviews=db.queryForList("""
                INSERT INTO movie_review(movie_id,customer_id,booking_id,rating,comment)
                SELECT movie_id,customer_id,booking_id,?,? FROM booking_terms b
                WHERE booking_id=? AND customer_id=? AND (status='COMPLETED' OR (status='CONFIRMED'
                    AND EXISTS (SELECT 1 FROM ticket t WHERE t.booking_id=b.booking_id AND t.status='USED')))
                ON CONFLICT (booking_id) DO NOTHING RETURNING review_id
                """,Long.class,input.rating,input.comment,id,actor.accountId());
        check(!reviews.isEmpty(),"Only one review per used or completed booking.");
        return ApiResponse.ok("Review published",reviews.getFirst());
    }

    @GetMapping("/movies/{id}/reviews")
    public ApiResponse<?> reviews(@PathVariable long id) {
        return ApiResponse.ok("Movie reviews",db.queryForList("""
                SELECT review_id,rating,comment,created_at FROM movie_review v JOIN movie m USING(movie_id)
                WHERE movie_id=? AND NOT hidden AND m.status='ACTIVE' ORDER BY review_id DESC
                """,id));
    }

    @PostMapping("/account/reviews/{id}/reports")
    public ApiResponse<?> report(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                 @Valid @RequestBody Reason input) {
        check(!db.queryForList("SELECT 1 FROM movie_review WHERE review_id=? AND NOT hidden FOR SHARE",id).isEmpty(),
                "Review unavailable.");
        check(db.update("""
                INSERT INTO review_report(review_id,reporter_id,reason) VALUES (?,?,?) ON CONFLICT DO NOTHING
                """,id,actor.accountId(),input.reason)==1,"Report already pending.");
        return ApiResponse.ok("Report submitted",id);
    }

    @GetMapping("/admin/moderation")
    public ApiResponse<?> moderation(@AuthenticationPrincipal AccountPrincipal actor) {
        cinema.require(actor,"SUPER_ADMIN");
        return ApiResponse.ok("Monitoring",Map.of("threads",threads(null,null,true),
                "reviews",db.queryForList("""
                    SELECT v.review_id,m.title,v.rating,v.comment,v.hidden,
                        (SELECT string_agg(r.reason,' • ') FROM review_report r
                        WHERE r.review_id=v.review_id AND r.status='PENDING') AS reports
                    FROM movie_review v JOIN movie m USING(movie_id) ORDER BY reports NULLS LAST,v.review_id DESC
                    """),
                "history",db.queryForList("""
                    SELECT actor_id,action,target_id,reason,event_at FROM audit_event
                    WHERE target_type='REVIEW' ORDER BY entry_id DESC
                    """)));
    }

    @PostMapping("/admin/moderation/{id}")
    public ApiResponse<?> moderate(@AuthenticationPrincipal AccountPrincipal actor,@PathVariable long id,
                                   @Valid @RequestBody Moderation input) {
        cinema.require(actor,"SUPER_ADMIN");
        check(db.update("UPDATE movie_review SET hidden=? WHERE review_id=?",input.hidden,id)==1,"Review unavailable.");
        long audit=db.queryForObject("""
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome,reason)
                VALUES (?,?,'REVIEW',?,'SUCCESS',?) RETURNING entry_id
                """,Long.class,actor.accountId(),input.hidden?"HIDE":"PUBLISH",Long.toString(id),input.reason);
        db.update("UPDATE review_report SET audit_id=?,status='RESOLVED' WHERE review_id=? AND status='PENDING'",audit,id);
        return ApiResponse.ok("Decision saved",id);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(new ApiError(false,e.getReason(),List.of()));
    }
}
