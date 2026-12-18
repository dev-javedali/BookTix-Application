package com.booktix.cinema;

import static org.springframework.http.HttpStatus.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TicketService {
    private final JdbcTemplate db;
    private final String key;

    TicketService(JdbcTemplate db,
            @Value("${BOOKTIX_TICKET_KEY:${booktix.security.recovery-code-pepper:}}") String key) {
        this.db = db;
        this.key = key;
    }

    public record Pass(long booking, long seatId, String title, String city, String branch,
            String screen, OffsetDateTime start, String seat, BigDecimal total, String payment,
            String bookingStatus, String status) {}
    public record Decision(boolean accepted, String result, String seat) {}

    // One opaque reference per booking seat. Only its SHA-256 digest is persisted.
    String reference(long seatId) {
        if (key.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Ticket key is not configured.");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] value = mac.doFinal(("booktix:ticket:v1:" + seatId).getBytes(StandardCharsets.UTF_8));
            return "BT1-" + Base64.getUrlEncoder().withoutPadding().encodeToString(value);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] digest(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    void issue(long booking, long customer) {
        for (long seat : db.queryForList("""
                SELECT l.booking_seat_id FROM booking_seat l JOIN booking b USING(booking_id)
                WHERE b.booking_id=? AND b.customer_id=? AND b.status='CONFIRMED' AND l.status='ACTIVE'
                AND (b.total=0 OR (SELECT p.status='SUCCESS' AND p.amount=b.total
                    FROM payment p WHERE p.booking_id=b.booking_id ORDER BY payment_id DESC LIMIT 1))
                AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.booking_seat_id=l.booking_seat_id)
                ORDER BY l.booking_seat_id
                """, Long.class, booking, customer)) {
            db.update("""
                    INSERT INTO ticket(booking_id,booking_seat_id,owner_id,qr_digest,status)
                    VALUES (?,?,?,?,'VALID') ON CONFLICT (booking_seat_id) DO NOTHING
                    """, booking, seat, customer, digest(reference(seat)));
        }
    }

    private static final String HISTORY = """
            SELECT b.booking_id,l.booking_seat_id,m.title,c.name,h.name,r.name,s.starts_at,a.label,b.total,
                CASE WHEN b.total=0 THEN 'FREE' ELSE coalesce(p.status,'NONE') END,b.status,
                CASE WHEN l.status<>'ACTIVE' THEN l.status
                     WHEN b.status<>'CONFIRMED' THEN b.status
                     WHEN s.status NOT IN ('SCHEDULED','ACTIVE') THEN s.status
                     WHEN b.total>0 AND (p.status IS DISTINCT FROM 'SUCCESS' OR p.amount<>b.total) THEN 'UNPAID'
                     ELSE coalesce(t.status,'READY') END
            FROM booking b JOIN booking_seat l ON l.booking_id=b.booking_id
            JOIN screening s ON s.screening_id=b.screening_id JOIN movie m ON m.movie_id=s.movie_id
            JOIN screen r ON r.screen_id=s.screen_id JOIN cinema_branch h ON h.branch_id=r.branch_id
            JOIN city c ON c.city_id=h.city_id JOIN seat a ON a.seat_id=l.seat_id
            LEFT JOIN ticket t ON t.booking_seat_id=l.booking_seat_id
            LEFT JOIN LATERAL (SELECT status,amount FROM payment WHERE booking_id=b.booking_id
                ORDER BY payment_id DESC LIMIT 1) p ON true
            WHERE b.customer_id=? AND EXISTS (SELECT 1 FROM account WHERE account_id=b.customer_id
                AND role='CUSTOMER' AND status='ACTIVE')
            """;

    List<Pass> history(long customer, long seat) {
        return db.query(HISTORY + """
                AND (?=0 OR l.booking_seat_id=?) ORDER BY b.created_at DESC,b.booking_id DESC,a.label
                """, (r,n) -> new Pass(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4),
                r.getString(5), r.getString(6), r.getObject(7, OffsetDateTime.class), r.getString(8),
                r.getBigDecimal(9), r.getString(10), r.getString(11), r.getString(12)), customer, seat, seat);
    }

    @Transactional
    public Pass open(long customer, long seat) {
        if (seat <= 0) throw new ResponseStatusException(NOT_FOUND, "Ticket not found.");
        Pass pass = history(customer, seat).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Ticket not found."));
        // Confirmed orders from M05 predate ticket issuance.
        if (pass.status().equals("READY")) {
            issue(pass.booking(), customer);
            pass = history(customer, seat).getFirst();
        }
        if (!List.of("VALID","USED").contains(pass.status()) || db.queryForList("""
                SELECT 1 FROM ticket WHERE owner_id=? AND booking_seat_id=? AND qr_digest=?
                """, customer, seat, digest(reference(seat))).isEmpty())
            throw new ResponseStatusException(CONFLICT, "Ticket unavailable.");
        return pass;
    }

    public record Screening(long id, String title, String screen, OffsetDateTime start) {}

    List<Screening> screenings(long actor, long branch) {
        return db.query("""
                SELECT s.screening_id,m.title,r.name,s.starts_at
                FROM screening s JOIN screen r USING(screen_id) JOIN movie m USING(movie_id)
                WHERE r.branch_id=? AND s.status IN ('SCHEDULED','ACTIVE') AND s.ends_at>clock_timestamp()
                AND EXISTS (SELECT 1 FROM admin_assignment x JOIN admin d ON d.account_id=x.admin_id
                    JOIN account a ON a.account_id=d.account_id
                    WHERE x.admin_id=? AND x.branch_id=r.branch_id AND x.revoked_at IS NULL
                    AND x.status='ACTIVE' AND d.status='ACTIVE' AND a.status='ACTIVE' AND a.role='BRANCH_ADMIN')
                ORDER BY s.starts_at,r.name
                """, (r,n) -> new Screening(r.getLong(1),r.getString(2),r.getString(3),
                        r.getObject(4,OffsetDateTime.class)), branch, actor);
    }

    private record Match(long id, long seat, long booking, long show, String label, String result) {}

    @Transactional
    public Decision admit(long actor, long show, String code) {
        if (db.queryForList("""
                SELECT 1 FROM screening s JOIN screen r USING(screen_id)
                JOIN cinema_branch h USING(branch_id) JOIN city c USING(city_id)
                JOIN admin_assignment x ON x.branch_id=h.branch_id JOIN admin d ON d.account_id=x.admin_id
                JOIN account a ON a.account_id=d.account_id
                WHERE s.screening_id=? AND x.admin_id=? AND x.revoked_at IS NULL AND x.status='ACTIVE'
                AND a.role='BRANCH_ADMIN' AND d.admin_type='BRANCH_ADMIN' AND a.status='ACTIVE'
                AND d.status='ACTIVE' AND r.status='ACTIVE' AND h.status='ACTIVE' AND c.status='ACTIVE'
                FOR SHARE OF s,r,h,c,x,d,a
                """, show, actor).isEmpty())
            throw new ResponseStatusException(FORBIDDEN, "Assigned branch staff required.");

        var match = db.query("""
                SELECT t.ticket_id,l.booking_seat_id,b.booking_id,b.screening_id,a.label,
                    CASE WHEN s.screening_id<>? THEN 'WRONG_SCREENING'
                         WHEN t.status='USED' OR t.used_at IS NOT NULL THEN 'ALREADY_USED'
                         WHEN t.status<>'VALID' OR b.status<>'CONFIRMED' OR l.status<>'ACTIVE'
                           OR s.status NOT IN ('SCHEDULED','ACTIVE') OR i.state<>'BOOKED'
                           OR s.ends_at<=clock_timestamp() OR a.status<>'ACTIVE' THEN 'INVALID'
                         WHEN b.total>0 AND (SELECT p.status='SUCCESS' AND p.amount=b.total
                             FROM payment p WHERE p.booking_id=b.booking_id ORDER BY payment_id DESC LIMIT 1)
                             IS NOT TRUE THEN 'UNPAID'
                         ELSE 'ACCEPTED' END
                FROM ticket t JOIN booking_seat l USING(booking_seat_id,booking_id)
                JOIN booking b ON b.booking_id=l.booking_id JOIN screening s ON s.screening_id=b.screening_id
                JOIN seat a ON a.seat_id=l.seat_id
                JOIN screening_seat i ON i.screening_id=s.screening_id AND i.seat_id=l.seat_id
                WHERE t.qr_digest=? FOR UPDATE OF t FOR SHARE OF b,l,s,i,a
                """, (r,n) -> new Match(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),
                        r.getString(5),r.getString(6)), show, digest(code)).stream().findFirst().orElse(null);
        String result = match == null ? "UNKNOWN" : match.result();
        boolean accepted = result.equals("ACCEPTED");
        if (accepted) {
            db.update("UPDATE ticket SET status='USED',used_at=clock_timestamp() WHERE ticket_id=?", match.id());
        }
        UUID request = UUID.randomUUID();
        if (match != null) {
            db.update("""
                    INSERT INTO admission_scan(ticket_id,booking_seat_id,booking_id,screening_id,request_id,result)
                    VALUES (?,?,?,?,?,?)
                    """, match.id(), match.seat(), match.booking(), match.show(), request, result);
        }
        db.update("""
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome)
                VALUES (?,'ADMISSION_SCAN','SCAN',?,?)
                """, actor, request.toString(), result);
        return new Decision(accepted, result, accepted ? match.label() : null);
    }
}
