package com.booktix.cinema;

import static org.springframework.http.HttpStatus.*;

import com.booktix.cinema.CheckoutController.Attempt;
import com.booktix.cinema.CheckoutController.Simulation;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CheckoutService {
    private final JdbcTemplate db;
    private final TicketService tickets;

    public CheckoutService(JdbcTemplate db, TicketService tickets) {
        this.tickets = tickets;
        this.db = db;
    }

    public record Result(Long bookingId, BigDecimal total, String currency) {}
    private record Command(long id, byte[] hash, String result) {}
    private record Policy(long id, int minutes) {}

    private static byte[] fingerprint(long hold, Attempt attempt) {
        try {
            String canonical = hold + ":" + attempt.branchId() + ":" + attempt.simulation();
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public Result pay(long customer, long hold, String key, Attempt attempt) {
        if (key.isBlank() || key.length() > 255)
            throw new ResponseStatusException(BAD_REQUEST, "Invalid payment request key.");
        if (db.queryForList("""
                SELECT account_id FROM account WHERE account_id=? AND role='CUSTOMER'
                  AND status='ACTIVE' FOR UPDATE
                """, customer).isEmpty())
            throw new ResponseStatusException(FORBIDDEN, "Active customer required.");

        // Replays must also work after conversion, expiry or show start.
        byte[] hash = fingerprint(hold, attempt);
        db.update("""
                INSERT INTO command(actor_id,operation,idempotency_key,payload_hash)
                VALUES (?,'CHECKOUT',?,?) ON CONFLICT DO NOTHING
                """, customer, key, hash);
        Command command = db.queryForObject("""
                SELECT command_id,payload_hash,result_id FROM command
                WHERE actor_id=? AND operation='CHECKOUT' AND idempotency_key=? FOR UPDATE
                """, (r,n) -> new Command(r.getLong(1), r.getBytes(2), r.getString(3)), customer, key);
        if (!Arrays.equals(hash, command.hash()))
            throw new ResponseStatusException(CONFLICT, "Request key already used for another payment.");
        if (command.result() != null) {
            if (command.result().startsWith("DECLINED:"))
                return new Result(null, new BigDecimal(command.result().substring(9)), "PKR");
            long id = Long.parseLong(command.result());
            return new Result(id, db.queryForObject(
                    "SELECT total FROM booking WHERE booking_id=? AND customer_id=?", BigDecimal.class, id, customer), "PKR");
        }

        long show = db.queryForList("SELECT screening_id FROM seat_hold WHERE hold_id=? AND owner_id=?",
                Long.class, hold, customer).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Seat hold not found."));
        lockShow(show, attempt.branchId());
        checkDeadline(hold, show);
        var prices = db.queryForList("""
                SELECT l.price FROM hold_line l
                JOIN screening_seat i USING(screening_id,screen_id,seat_id)
                JOIN seat t USING(screen_id,seat_id)
                WHERE l.hold_id=? AND l.screening_id=? AND l.status='ACTIVE'
                  AND i.state='HELD' AND t.status='ACTIVE'
                ORDER BY l.seat_id FOR UPDATE OF i,l FOR SHARE OF t
                """, BigDecimal.class, hold, show);
        if (prices.isEmpty() || prices.size() > 12 || prices.size() != db.queryForObject(
                "SELECT count(*) FROM hold_line WHERE hold_id=?", Integer.class, hold))
            throw new ResponseStatusException(CONFLICT, "Seat availability changed.");
        BigDecimal total = prices.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.precision() > 12)
            throw new ResponseStatusException(CONFLICT, "Total exceeds booking limit.");

        var policy = db.query("""
                SELECT policy_id,cutoff_minutes FROM policy WHERE branch_id=? AND policy_type='CANCELLATION'
                  AND decision='APPROVED' AND effective_at<=clock_timestamp() AND cutoff_minutes IS NOT NULL
                ORDER BY version DESC LIMIT 1 FOR SHARE
                """, (r,n) -> new Policy(r.getLong(1), r.getInt(2)), attempt.branchId()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(CONFLICT, "No approved cancellation policy for this branch."));
        checkDeadline(hold, show);
        if (attempt.simulation() == Simulation.DECLINE) {
            record(command.id(), "DECLINED:" + total.toPlainString());
            return new Result(null, total, "PKR");
        }

        long booking = db.queryForObject("""
                INSERT INTO booking(hold_id,customer_id,screening_id,policy_id,cancellation_cutoff_minutes,total,status)
                VALUES (?,?,?,?,?,?,'CONFIRMED') RETURNING booking_id
                """, Long.class, hold, customer, show, policy.id(), policy.minutes(), total);
        db.update("""
                INSERT INTO booking_seat(booking_id,customer_id,screening_id,screen_id,seat_id,price)
                SELECT ?,?,screening_id,screen_id,seat_id,price FROM hold_line WHERE hold_id=? AND status='ACTIVE'
                """, booking, customer, hold);
        if (total.signum() > 0) {
            UUID operation = UUID.randomUUID();
            db.update("INSERT INTO payment(booking_id,amount,status,operation_id) VALUES (?,?,'SUCCESS',?)",
                    booking, total, operation);
            db.update("""
                    INSERT INTO ledger_entry(booking_id,kind,amount,status,operation_id)
                    VALUES (?,'PAYMENT',?,'SUCCESS',?)
                    """, booking, total, operation);
        }
        db.update("""
                UPDATE screening_seat i SET state='BOOKED' FROM hold_line l
                WHERE l.hold_id=? AND l.screening_id=i.screening_id AND l.seat_id=i.seat_id AND l.status='ACTIVE'
                """, hold);
        db.update("UPDATE hold_line SET status='CONVERTED' WHERE hold_id=?", hold);
        db.update("""
                INSERT INTO outbox(command_id,event_type,payload)
                VALUES (?,'BOOKING_CONFIRMED',jsonb_build_object('bookingId',?::bigint))
                """, command.id(), booking);
        tickets.issue(booking, customer);
        db.update("""
                INSERT INTO notification(customer_id,event_type,payload)
                VALUES (?,'BOOKING_CONFIRMED',jsonb_build_object('message',?::text))
                """, customer, "Booking #" + booking + " confirmed. Your tickets are ready.");
        record(command.id(), Long.toString(booking));
        // A late result rolls back every write, including the request key.
        if (db.update("""
                UPDATE seat_hold h SET status='CONVERTED' FROM screening s
                WHERE h.hold_id=? AND h.status='ACTIVE' AND h.screening_id=s.screening_id
                  AND clock_timestamp()<least(h.expires_at,s.starts_at)
                """, hold) != 1)
            throw new ResponseStatusException(CONFLICT, "Checkout deadline passed.");
        return new Result(booking, total, "PKR");
    }

    private void record(long command, String result) {
        db.update("UPDATE command SET result_id=? WHERE command_id=?", result, command);
    }

    private void lockShow(long show, long branch) {
        if (db.queryForList("""
                SELECT s.screening_id FROM screening s JOIN screen r USING(screen_id)
                JOIN cinema_branch b USING(branch_id) JOIN city c USING(city_id) JOIN movie m USING(movie_id)
                WHERE s.screening_id=? AND b.branch_id=? AND s.status IN ('ACTIVE','SCHEDULED')
                  AND r.status='ACTIVE' AND b.status='ACTIVE' AND c.status='ACTIVE' AND m.status='ACTIVE'
                FOR UPDATE OF s FOR SHARE OF r,b,c,m
                """, show, branch).isEmpty())
            throw new ResponseStatusException(CONFLICT, "Show or branch unavailable.");
    }

    private void checkDeadline(long hold, long show) {
        if (db.queryForList("""
                SELECT h.hold_id FROM seat_hold h JOIN screening s USING(screening_id)
                WHERE h.hold_id=? AND h.screening_id=? AND h.status='ACTIVE'
                  AND clock_timestamp()<least(h.expires_at,s.starts_at) FOR UPDATE OF h
                """, hold, show).isEmpty())
            throw new ResponseStatusException(CONFLICT, "Hold ended or show already started.");
    }
}
