package com.booktix.cinema;

import static org.springframework.http.HttpStatus.*;

import com.booktix.security.AccountPrincipal;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class BookingChanges {
    private final JdbcTemplate db;
    private final CinemaService cinema;
    private final SeatHoldService holds;
    private final TicketService tickets;

    BookingChanges(JdbcTemplate db, CinemaService cinema, SeatHoldService holds, TicketService tickets) {
        this.db = db;
        this.cinema = cinema;
        this.holds = holds;
        this.tickets = tickets;
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new ResponseStatusException(CONFLICT, message);
    }

    void staff(AccountPrincipal actor, long branch) {
        cinema.require(actor, "BRANCH_ADMIN");
        if (db.queryForList("""
                SELECT 1 FROM admin_assignment x JOIN cinema_branch h USING(branch_id)
                WHERE x.admin_id=? AND x.branch_id=? AND x.status='ACTIVE' AND x.revoked_at IS NULL
                AND h.status='ACTIVE' FOR SHARE OF x,h
                """, actor.accountId(), branch).isEmpty())
            throw new ResponseStatusException(FORBIDDEN, "Assigned branch staff required.");
    }

    void notice(long customer, String event, String message) {
        db.update("""
                INSERT INTO notification(customer_id,event_type,payload)
                VALUES (?,?,jsonb_build_object('message',?::text))
                """, customer,event,message);
    }

    public List<Map<String,Object>> terms(long customer) {
        return db.queryForList("""
                SELECT t.booking_id,t.status,t.cancel_until,t.transfer_until,t.policy_id,t.total,
                    t.changeable AND clock_timestamp()<t.cancel_until AS can_cancel,
                    t.changeable AND t.root_booking_id IS NULL AND clock_timestamp()>=t.cancel_until
                        AND clock_timestamp()<t.transfer_until AND NOT EXISTS (SELECT 1 FROM city_transfer x
                        WHERE x.source_booking_id=t.booking_id AND x.status IN ('PENDING','APPROVED')
                        AND x.deadline>clock_timestamp()) AS can_transfer,
                    NOT EXISTS (SELECT 1 FROM movie_review v WHERE v.booking_id=t.booking_id)
                        AND (t.status='COMPLETED' OR (t.status='CONFIRMED' AND EXISTS
                        (SELECT 1 FROM ticket k WHERE k.booking_id=t.booking_id AND k.status='USED'))) AS can_review,
                    coalesce(t.root_booking_id,t.booking_id) AS root,booking_balance(t.booking_id) AS balance
                FROM booking_terms t WHERE t.customer_id=? ORDER BY t.booking_id DESC
                """,customer);
    }

    private record Order(long id,long buyer,long show,long branch,long movie,long city,BigDecimal total,
                         String status,Long policy,boolean eligible,boolean cancel,boolean transfer) {}

    // Lock shows in a fixed order before orders and tickets. Admission takes a shared show lock.
    private Order lock(long booking, long buyer, long destination) {
        var shows = db.queryForList("""
                SELECT screening_id FROM screening WHERE screening_id IN
                    (SELECT screening_id FROM booking WHERE booking_id=? AND customer_id=?)
                    OR screening_id=? ORDER BY screening_id FOR UPDATE
                """,Long.class,booking,buyer,destination);
        if (shows.isEmpty() || db.queryForList("""
                SELECT 1 FROM booking WHERE booking_id=? AND customer_id=? FOR UPDATE
                """,booking,buyer).isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Booking not found.");
        db.queryForList("SELECT ticket_id FROM ticket WHERE booking_id=? ORDER BY ticket_id FOR UPDATE",booking);
        return db.queryForObject("""
                SELECT screening_id,branch_id,movie_id,city_id,total,status,policy_id,changeable,
                    clock_timestamp()<cancel_until,root_booking_id IS NULL AND clock_timestamp()>=cancel_until
                    AND clock_timestamp()<transfer_until AND clock_timestamp()<starts_at
                FROM booking_terms WHERE booking_id=?
                """,(r,n)->new Order(booking,buyer,r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),
                r.getBigDecimal(5),r.getString(6),r.getObject(7,Long.class),r.getBoolean(8),
                r.getBoolean(9),r.getBoolean(10)),booking);
    }

    private void ledger(long booking, Long transfer, String kind, BigDecimal amount, UUID operation) {
        db.update("""
                INSERT INTO ledger_entry(booking_id,transfer_id,kind,amount,status,operation_id)
                VALUES (?,?,?,?,'SUCCESS',?)
                """,booking,transfer,kind,amount,operation);
    }

    private UUID refund(long booking, Long transfer, BigDecimal amount) {
        UUID operation = null;
        for (var row : db.queryForList("""
                SELECT p.payment_id,p.amount-coalesce((SELECT sum(amount) FROM refund r
                    WHERE r.payment_id=p.payment_id AND r.status IN ('PENDING','SUCCESS')),0) AS remaining
                FROM booking b JOIN payment p ON p.booking_id IN (b.booking_id,b.root_booking_id)
                WHERE b.booking_id=? AND p.status='SUCCESS' ORDER BY p.payment_id DESC FOR UPDATE OF p
                """,booking)) {
            BigDecimal part = amount.min((BigDecimal)row.get("remaining"));
            if (part.signum()<=0) continue;
            operation = UUID.randomUUID();
            db.update("INSERT INTO refund(payment_id,amount,status,operation_id) VALUES (?,?,'SUCCESS',?)",
                    row.get("payment_id"),part,operation);
            ledger(booking,transfer,transfer==null ? "REFUND" : "TRANSFER_REFUND",part,operation);
            amount = amount.subtract(part);
        }
        check(amount.signum()==0,"Refund exceeds the outstanding payment.");
        return operation;
    }

    private void retire(Order order, boolean moved) {
        String status = moved ? "SUPERSEDED" : "CANCELLED";
        db.update("UPDATE ticket SET status=? WHERE booking_id=? AND status='VALID'",status,order.id);
        db.update("""
                UPDATE screening_seat i SET state=CASE WHEN a.status='ACTIVE' THEN 'AVAILABLE' ELSE 'BLOCKED' END
                FROM booking_seat l JOIN seat a USING(seat_id)
                WHERE l.booking_id=? AND i.screening_id=l.screening_id AND i.seat_id=l.seat_id
                AND l.status='ACTIVE' AND i.state='BOOKED'
                """,order.id);
        db.update("UPDATE booking_seat SET status=? WHERE booking_id=? AND status='ACTIVE'",status,order.id);
        db.update("UPDATE booking SET status=?,cancellation_policy_id=? WHERE booking_id=?",
                moved?"TRANSFERRED":"CANCELLED",moved?null:order.policy,order.id);
    }

    public void cancel(long buyer,long booking,long policy) {
        Order order=lock(booking,buyer,0);
        if ("CANCELLED".equals(order.status)) return;
        check(order.eligible && order.cancel && order.policy!=null && order.policy==policy,
                "Cancellation unavailable or policy changed. Refresh your booking.");
        cancelOrder(order);
        check(!db.queryForList("""
                SELECT 1 FROM booking_terms WHERE booking_id=? AND policy_id=? AND clock_timestamp()<cancel_until
                """,booking,policy).isEmpty(),"Cancellation deadline passed or policy changed.");
    }

    private void cancelOrder(Order order) {
        refund(order.id,null,order.total);
        retire(order,false);
        db.update("""
                UPDATE city_transfer SET status='EXPIRED' WHERE source_booking_id=? AND status IN ('PENDING','APPROVED')
                """,order.id);
        notice(order.buyer,"BOOKING_CANCELLED","Booking #"+order.id+" cancelled. Simulated refund PKR "+order.total);
    }

    public void cancelShow(AccountPrincipal actor,long branch,long show,String reason) {
        staff(actor,branch);
        check(!db.queryForList("""
                SELECT 1 FROM screening s JOIN screen r USING(screen_id)
                WHERE s.screening_id=? AND r.branch_id=? AND s.status IN ('SCHEDULED','ACTIVE')
                AND s.starts_at>clock_timestamp() FOR UPDATE OF s
                """,show,branch).isEmpty(),"Screening unavailable.");
        for (var row : db.queryForList("""
                SELECT booking_id,customer_id FROM booking WHERE screening_id=? AND status='CONFIRMED'
                ORDER BY booking_id
                """,show)) {
            Order order=lock((long)row.get("booking_id"),(long)row.get("customer_id"),0);
            check(order.eligible,"Resolve used or unsettled bookings before cancelling this show.");
            cancelOrder(order);
        }
        db.update("UPDATE hold_line SET status='RELEASED' WHERE screening_id=? AND status='ACTIVE'",show);
        db.update("UPDATE seat_hold SET status='RELEASED' WHERE screening_id=? AND status='ACTIVE'",show);
        db.update("UPDATE screening_seat SET state='AVAILABLE' WHERE screening_id=? AND state='HELD'",show);
        db.update("UPDATE screening SET status='CANCELLED' WHERE screening_id=?",show);
        db.update("UPDATE cinema_branch SET revision=revision+1 WHERE branch_id=?",branch);
        for (long buyer : db.queryForList("""
                UPDATE city_transfer x SET status='EXPIRED' FROM transfer_route r
                WHERE x.transfer_id=r.transfer_id AND r.destination_screening_id=?
                AND x.status IN ('PENDING','APPROVED') RETURNING x.customer_id
                """,Long.class,show)) notice(buyer,"TRANSFER_EXPIRED","Destination show cancelled. Your original booking is unchanged.");
        db.update("""
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome,reason)
                VALUES (?,'CANCEL_SHOW','SCREENING',?,'SUCCESS',?)
                """,actor.accountId(),Long.toString(show),reason);
    }

    public List<Map<String,Object>> destinations(long buyer,long booking) {
        return db.queryForList("""
                SELECT s.screening_id,s.starts_at,s.price,c.name AS city,h.name AS branch,r.name AS screen
                FROM booking_terms t JOIN screening s USING(movie_id) JOIN screen r USING(screen_id)
                JOIN cinema_branch h ON h.branch_id=r.branch_id JOIN city c ON c.city_id=h.city_id
                WHERE t.booking_id=? AND t.customer_id=? AND t.city_id<>c.city_id AND t.changeable
                AND s.status IN ('SCHEDULED','ACTIVE') AND s.starts_at>clock_timestamp()
                AND r.status='ACTIVE' AND h.status='ACTIVE' AND c.status='ACTIVE' ORDER BY s.starts_at
                """,booking,buyer);
    }

    private long destination(Order source,long show) {
        return db.queryForList("""
                SELECT h.branch_id FROM screening s JOIN screen r USING(screen_id)
                JOIN cinema_branch h USING(branch_id) JOIN city c USING(city_id) JOIN movie m USING(movie_id)
                WHERE s.screening_id=? AND s.movie_id=? AND h.city_id<>? AND s.starts_at>clock_timestamp()
                AND s.status IN ('SCHEDULED','ACTIVE') AND r.status='ACTIVE' AND h.status='ACTIVE'
                AND c.status='ACTIVE' AND m.status='ACTIVE' FOR SHARE OF r,h,c,m
                """,Long.class,show,source.movie,source.city).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(CONFLICT,"Choose the same film in another city."));
    }

    public long request(long buyer,long booking,long show,String reason) {
        Order order=lock(booking,buyer,show);
        check(order.eligible && order.transfer,"Outside the transfer window or ticket already used.");
        long branch=destination(order,show);
        for (long expired : db.queryForList("""
                UPDATE city_transfer SET status='EXPIRED' WHERE root_booking_id=?
                AND status IN ('PENDING','APPROVED') AND deadline<=clock_timestamp() RETURNING transfer_id
                """,Long.class,booking))
            notice(buyer,"TRANSFER_EXPIRED","Transfer #"+expired+" expired. No replacement was issued.");
        check(db.queryForList("""
                SELECT 1 FROM city_transfer WHERE root_booking_id=? AND status IN ('PENDING','APPROVED','COMPLETED')
                """,booking).isEmpty(),"A transfer already exists.");
        long id=db.queryForObject("""
                INSERT INTO city_transfer(root_booking_id,source_booking_id,customer_id,status,deadline)
                SELECT booking_id,booking_id,customer_id,'PENDING',least(starts_at,
                    (SELECT starts_at FROM screening WHERE screening_id=?))
                FROM booking_terms WHERE booking_id=? RETURNING transfer_id
                """,Long.class,show,booking);
        db.update("""
                INSERT INTO transfer_route(transfer_id,original_screening_id,destination_screening_id,
                    original_branch_id,destination_branch_id) VALUES (?,?,?,?,?)
                """,id,order.show,show,order.branch,branch);
        db.update("INSERT INTO transfer_review(transfer_id,request_reason) VALUES (?,?)",id,reason);
        check(!db.queryForList("""
                SELECT 1 FROM booking_terms WHERE booking_id=? AND clock_timestamp()>=cancel_until
                AND clock_timestamp()<transfer_until
                """,booking).isEmpty(),"Transfer window changed.");
        notice(buyer,"TRANSFER_REQUESTED","Transfer #"+id+" sent to the original branch.");
        return id;
    }

    public List<Map<String,Object>> transfers(Long customer,Long branch) {
        return db.queryForList("""
                SELECT x.transfer_id,x.source_booking_id,x.destination_booking_id,x.deadline,
                    CASE WHEN x.status IN ('PENDING','APPROVED') AND x.deadline<=clock_timestamp()
                        THEN 'EXPIRED' ELSE x.status END AS status,
                    v.request_reason,v.rejection_reason,r.destination_screening_id,h.name AS branch,
                    c.name AS city,m.title,s.starts_at,s.price,b.total
                FROM city_transfer x JOIN transfer_route r USING(transfer_id) JOIN transfer_review v USING(transfer_id)
                JOIN booking b ON b.booking_id=x.source_booking_id JOIN screening s ON s.screening_id=r.destination_screening_id
                JOIN movie m ON m.movie_id=s.movie_id JOIN cinema_branch h ON h.branch_id=r.destination_branch_id
                JOIN city c ON c.city_id=h.city_id WHERE x.customer_id=? OR r.original_branch_id=?
                ORDER BY x.transfer_id DESC
                """,customer,branch);
    }

    private record Route(long booking,long buyer,long show,long branch) {}
    private Route route(long id,Long buyer,Long branch) {
        return db.query("""
                SELECT x.source_booking_id,x.customer_id,r.destination_screening_id,r.destination_branch_id
                FROM city_transfer x JOIN transfer_route r USING(transfer_id)
                WHERE x.transfer_id=? AND (x.customer_id=? OR r.original_branch_id=?)
                """,(r,n)->new Route(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)),id,buyer,branch)
                .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Transfer not found."));
    }

    public void decide(AccountPrincipal actor,long branch,long id,boolean approve,String reason) {
        staff(actor,branch);
        Route route=route(id,null,branch);
        Order order=lock(route.booking,route.buyer,route.show);
        check(!approve || (order.eligible && destination(order,route.show)==route.branch),"Original ticket unavailable.");
        check(approve || (reason!=null && !reason.isBlank()),"Provide a rejection reason.");
        String status=approve?"APPROVED":"REJECTED";
        check(db.update("""
                UPDATE city_transfer SET status=?,reviewer_id=?,deadline=least(deadline,clock_timestamp()+interval '10 minutes')
                WHERE transfer_id=? AND status='PENDING' AND deadline>clock_timestamp()
                """,status,actor.accountId(),id)==1,"Request expired or already reviewed.");
        db.update("""
                UPDATE transfer_review v SET reviewed_by=?,reviewed_at=clock_timestamp(),rejection_reason=?,
                    approval_expires_at=CASE WHEN x.status='APPROVED' THEN x.deadline END
                FROM city_transfer x WHERE x.transfer_id=v.transfer_id AND x.transfer_id=?
                """,actor.accountId(),approve?null:reason,id);
        cinema.audit(actor,"TRANSFER_"+status,"TRANSFER",id);
        notice(route.buyer,"TRANSFER_"+status,"Transfer #"+id+(approve?" approved. Select seats before the deadline.":" rejected. "+reason));
    }

    public long complete(long buyer,long id,List<Long> seats,BigDecimal expected,boolean pay) {
        Route route=route(id,buyer,null);
        Order order=lock(route.booking,buyer,route.show);
        var previous=db.queryForList("""
                SELECT destination_booking_id FROM city_transfer WHERE transfer_id=? AND status='COMPLETED'
                """,Long.class,id);
        if (!previous.isEmpty()) {
            long booking=previous.getFirst();
            var saved=db.queryForList("SELECT seat_id FROM booking_seat WHERE booking_id=? ORDER BY seat_id",Long.class,booking);
            check(saved.equals(seats.stream().sorted().toList()) && db.queryForObject(
                    "SELECT total=? FROM booking WHERE booking_id=?",Boolean.class,expected,booking),
                    "This transfer was already completed with another selection.");
            return booking;
        }
        check(order.eligible && destination(order,route.show)==route.branch,"Original or destination unavailable.");
        check(!db.queryForList("""
                SELECT 1 FROM city_transfer WHERE transfer_id=? AND status='APPROVED' AND deadline>clock_timestamp()
                FOR UPDATE
                """,id).isEmpty(),"Approval required or expired.");
        // The destination hold never leaves this transaction. Any failure rolls it back.
        var hold=holds.create(buyer,route.show,seats);
        check(hold.total().compareTo(expected)==0 && hold.total().precision()<=12,"Price changed. Refresh and confirm again.");
        check(db.queryForList("""
                SELECT 1 FROM hold_line l JOIN seat a USING(seat_id)
                WHERE l.hold_id=? AND a.status='ACTIVE' FOR SHARE OF a
                """,hold.holdId()).size()==seats.size(),"A destination seat was blocked.");
        BigDecimal delta=hold.total().subtract(order.total);
        check(delta.signum()<=0 || pay,"Simulated payment declined. Original booking unchanged.");
        var ids=db.queryForList("""
                INSERT INTO booking(root_booking_id,hold_id,customer_id,screening_id,policy_id,cancellation_cutoff_minutes,total,status)
                SELECT ?,?,?,?,policy_id,cutoff_minutes,?,'CONFIRMED' FROM policy
                WHERE branch_id=? AND policy_type='CANCELLATION' AND decision='APPROVED'
                AND effective_at<=clock_timestamp() AND cutoff_minutes IS NOT NULL ORDER BY version DESC LIMIT 1
                RETURNING booking_id
                """,Long.class,order.id,hold.holdId(),buyer,route.show,hold.total(),route.branch);
        check(!ids.isEmpty(),"Destination requires an approved policy.");
        long booking=ids.getFirst();
        db.update("""
                INSERT INTO booking_seat(booking_id,customer_id,screening_id,screen_id,seat_id,price)
                SELECT ?,?,screening_id,screen_id,seat_id,price FROM hold_line WHERE hold_id=?
                """,booking,buyer,hold.holdId());
        UUID op=null;
        if (delta.signum()>0) {
            op=UUID.randomUUID();
            db.update("INSERT INTO payment(booking_id,amount,status,operation_id) VALUES (?,?,'SUCCESS',?)",booking,delta,op);
            ledger(booking,id,"TRANSFER_PAYMENT",delta,op);
        } else if (delta.signum()<0) op=refund(order.id,id,delta.negate());
        db.update("""
                INSERT INTO transfer_amount(transfer_id,original_amount,destination_amount,price_difference,
                    adjustment_type,adjustment_transaction_id) VALUES (?,?,?,?,?,?)
                """,id,order.total,hold.total(),delta,delta.signum()==0?"NONE":delta.signum()>0?"PAYMENT":"REFUND",op);
        retire(order,true);
        db.update("""
                UPDATE screening_seat i SET state='BOOKED' FROM hold_line l WHERE l.hold_id=?
                AND i.screening_id=l.screening_id AND i.seat_id=l.seat_id
                """,hold.holdId());
        db.update("UPDATE hold_line SET status='CONVERTED' WHERE hold_id=?",hold.holdId());
        db.update("UPDATE seat_hold SET status='CONVERTED' WHERE hold_id=?",hold.holdId());
        tickets.issue(booking,buyer);
        check(db.queryForObject("SELECT count(*) FROM ticket WHERE booking_id=?",Integer.class,booking)==seats.size(),
                "Ticket issue failed.");
        db.update("""
                INSERT INTO transfer_result(transfer_id,root_booking_id,destination_booking_id,policy_id)
                SELECT ?,?,booking_id,policy_id FROM booking WHERE booking_id=?
                """,id,order.id,booking);
        notice(buyer,"TRANSFER_COMPLETED","Transfer #"+id+" complete. Booking #"+booking+" · PKR difference "+delta);
        check(db.update("""
                UPDATE city_transfer SET status='COMPLETED',destination_booking_id=?
                WHERE transfer_id=? AND status='APPROVED' AND deadline>clock_timestamp()
                AND NOT EXISTS (SELECT 1 FROM screening WHERE screening_id IN (?,?) AND starts_at<=clock_timestamp())
                """,booking,id,order.show,route.show)==1,"Transfer deadline passed.");
        return booking;
    }
}
