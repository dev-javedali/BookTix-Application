package com.booktix.cinema;

import java.math.BigDecimal;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class SeatHoldService {
    private static final int HOLD_MINUTES = 10;
    private static final int MAX_SEATS = 12;
    private final JdbcTemplate db;

    public SeatHoldService(JdbcTemplate db) { this.db = db; }

    @Transactional
    public List<Map<String,Object>> seats(long screeningId) {
        expire(screeningId);
        return db.queryForList("""
            SELECT seat.seat_id, seat.label, seat.seat_type, inventory.state, seat_price(show,seat) AS price
            FROM screening_seat inventory
            JOIN seat ON seat.seat_id=inventory.seat_id AND seat.screen_id=inventory.screen_id
            JOIN screening show ON show.screening_id=inventory.screening_id
            JOIN screen room ON room.screen_id=show.screen_id
            JOIN cinema_branch branch ON branch.branch_id=room.branch_id
            JOIN city ON city.city_id=branch.city_id
            JOIN movie ON movie.movie_id=show.movie_id
            WHERE inventory.screening_id=?
              AND show.status IN ('SCHEDULED','ACTIVE') AND show.starts_at>now()
              AND room.status='ACTIVE' AND branch.status='ACTIVE' AND city.status='ACTIVE' AND movie.status='ACTIVE'
            ORDER BY seat.label
            """, screeningId);
    }

    @Transactional
    public HoldResult create(long customerId, long screeningId, List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size()>MAX_SEATS
                || ids.stream().anyMatch(id -> id==null || id<=0)
                || ids.stream().distinct().count()!=ids.size())
            throw new ResponseStatusException(BAD_REQUEST, "Choose between 1 and 12 different seats.");
        var shows = db.query("""
            SELECT s.screen_id,s.price
            FROM screening s
            JOIN screen room ON room.screen_id=s.screen_id
            JOIN cinema_branch branch ON branch.branch_id=room.branch_id
            JOIN city ON city.city_id=branch.city_id
            JOIN movie ON movie.movie_id=s.movie_id
            WHERE s.screening_id=? AND s.status IN ('SCHEDULED','ACTIVE') AND s.starts_at>now()
              AND room.status='ACTIVE' AND branch.status='ACTIVE'
              AND city.status='ACTIVE' AND movie.status='ACTIVE'
            FOR UPDATE OF s
            """, (rs,n) -> new Show(rs.getLong(1),rs.getBigDecimal(2)), screeningId);
        if (shows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Showtime is no longer available.");
        expire(screeningId);
        Show show=shows.getFirst();
        StringJoiner marks=new StringJoiner(",");
        ids.forEach(x -> marks.add("?"));
        List<Object> args=new ArrayList<>();
        args.add(screeningId); args.add(show.screenId()); args.addAll(ids);
        List<Long> available=db.query(
            "SELECT inventory.seat_id FROM screening_seat inventory JOIN seat ON seat.seat_id=inventory.seat_id AND seat.screen_id=inventory.screen_id "
            +"WHERE inventory.screening_id=? AND inventory.screen_id=? AND seat.status='ACTIVE' AND inventory.seat_id IN ("+marks+") "
            +"AND inventory.state='AVAILABLE' ORDER BY inventory.seat_id FOR UPDATE OF inventory",
            (rs,n)->rs.getLong(1),args.toArray());
        if (available.size()!=ids.size())
            throw new ResponseStatusException(CONFLICT,"One or more selected seats are no longer available.");
        OffsetDateTime expiry=db.queryForObject(
            "SELECT LEAST(now() + (? * interval '1 minute'), starts_at) FROM screening WHERE screening_id=?",
            OffsetDateTime.class,HOLD_MINUTES,screeningId);
        KeyHolder key=new GeneratedKeyHolder();
        PreparedStatementCreator insert=connection -> {
            var ps=connection.prepareStatement(
                "INSERT INTO seat_hold(owner_id,screening_id,expires_at,status) VALUES (?,?,?,'ACTIVE')",
                new String[] { "hold_id" });
            ps.setLong(1,customerId); ps.setLong(2,screeningId); ps.setObject(3,expiry); return ps;
        };
        db.update(insert,key);
        Number generated=key.getKey();
        if (generated==null) throw new IllegalStateException("Could not create seat hold.");
        long holdId=generated.longValue();
        for (Long id:ids) {
            db.update("INSERT INTO hold_line(hold_id,screening_id,screen_id,seat_id,price,status) SELECT ?,?,?,?,seat_price(s,a),'ACTIVE' FROM screening s JOIN seat a USING(screen_id) WHERE s.screening_id=? AND a.seat_id=?",
                holdId,screeningId,show.screenId(),id,screeningId,id);
            if (db.update("UPDATE screening_seat SET state='HELD' WHERE screening_id=? AND seat_id=? AND state='AVAILABLE'",
                screeningId,id)!=1) throw new ResponseStatusException(CONFLICT,"A selected seat was just taken.");
        }
        List<String> labels=db.queryForList(
            "SELECT seat.label FROM hold_line line JOIN seat ON seat.seat_id=line.seat_id WHERE line.hold_id=? ORDER BY seat.label",
            String.class,holdId);
        List<Long> seatIds=db.queryForList("SELECT seat_id FROM hold_line WHERE hold_id=? AND status='ACTIVE' ORDER BY seat_id",Long.class,holdId);
        return new HoldResult(holdId,expiry,db.queryForObject("SELECT sum(price) FROM hold_line WHERE hold_id=? AND status='ACTIVE'",BigDecimal.class,holdId),labels,seatIds,false);
    }

    @Transactional
    public HoldResult replace(long customerId,long holdId,List<Long> ids) {
        validateSeatIds(ids);
        var owned=db.query(
            "SELECT screening_id FROM seat_hold WHERE hold_id=? AND owner_id=?",
            (rs,n)->rs.getLong(1),holdId,customerId);
        if (owned.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Seat hold was not found.");
        long screeningId=owned.getFirst();

        var shows=db.query("""
            SELECT s.screen_id,s.price
            FROM screening s
            JOIN screen room ON room.screen_id=s.screen_id
            JOIN cinema_branch branch ON branch.branch_id=room.branch_id
            JOIN city ON city.city_id=branch.city_id
            JOIN movie ON movie.movie_id=s.movie_id
            WHERE s.screening_id=? AND s.status IN ('SCHEDULED','ACTIVE') AND s.starts_at>now()
              AND room.status='ACTIVE' AND branch.status='ACTIVE'
              AND city.status='ACTIVE' AND movie.status='ACTIVE'
            FOR UPDATE OF s
            """,(rs,n)->new Show(rs.getLong(1),rs.getBigDecimal(2)),screeningId);
        if (shows.isEmpty()) {
            var terminal=db.query("""
                SELECT hold.status,hold.expires_at,screening.starts_at
                FROM seat_hold hold JOIN screening ON screening.screening_id=hold.screening_id
                WHERE hold.hold_id=? AND hold.owner_id=? FOR UPDATE OF hold
                """,(rs,n)->new HoldState(rs.getString(1),rs.getObject(2,OffsetDateTime.class),rs.getObject(3,OffsetDateTime.class)),
                holdId,customerId);
            if (terminal.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Seat hold was not found.");
            HoldState state=terminal.getFirst();
            OffsetDateTime now=db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class);
            if ("EXPIRED".equals(state.status())
                    || state.expiresAt()==null || !state.expiresAt().isAfter(now)
                    || !state.startsAt().isAfter(now)) {
                expireHold(holdId);
                return new HoldResult(holdId,state.expiresAt(),BigDecimal.ZERO,List.of(),List.of(),true);
            }
            throw new ResponseStatusException(NOT_FOUND,"Showtime is no longer available.");
        }
        expire(screeningId);

        var holdRows=db.query(
            "SELECT status,expires_at FROM seat_hold WHERE hold_id=? AND owner_id=? FOR UPDATE",
            (rs,n)->Map.entry(rs.getString(1),rs.getObject(2,OffsetDateTime.class)),holdId,customerId);
        if (holdRows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Seat hold was not found.");
        var hold=holdRows.getFirst();
        OffsetDateTime expiry=hold.getValue();
        if ("EXPIRED".equals(hold.getKey()))
            return new HoldResult(holdId,expiry,BigDecimal.ZERO,List.of(),List.of(),true);
        if (!"ACTIVE".equals(hold.getKey()))
            throw new ResponseStatusException(CONFLICT,"This seat hold is no longer active.");
        OffsetDateTime now=db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class);
        if (expiry==null || !expiry.isAfter(now)) {
            expireHold(holdId);
            return new HoldResult(holdId,expiry,BigDecimal.ZERO,List.of(),List.of(),true);
        }

        Show show=shows.getFirst();
        StringJoiner marks=new StringJoiner(",");
        ids.forEach(x->marks.add("?"));
        List<Object> args=new ArrayList<>();
        args.add(screeningId); args.add(show.screenId()); args.addAll(ids);
        var inventory=db.query(
            "SELECT inventory.seat_id,inventory.state FROM screening_seat inventory "
            +"JOIN seat ON seat.seat_id=inventory.seat_id AND seat.screen_id=inventory.screen_id "
            +"WHERE inventory.screening_id=? AND inventory.screen_id=? AND seat.status='ACTIVE' "
            +"AND inventory.seat_id IN ("+marks+") ORDER BY inventory.seat_id FOR UPDATE OF inventory",
            (rs,n)->Map.entry(rs.getLong(1),rs.getString(2)),args.toArray());
        if (inventory.size()!=ids.size())
            throw new ResponseStatusException(CONFLICT,"One or more selected seats are not part of this screening.");

        List<Long> current=db.query(
            "SELECT seat_id FROM hold_line WHERE hold_id=? AND status='ACTIVE' ORDER BY seat_id FOR UPDATE",
            (rs,n)->rs.getLong(1),holdId);
        var currentSet=new java.util.HashSet<>(current);
        var requestedSet=new java.util.HashSet<>(ids);
        for (var row:inventory) {
            String state=row.getValue();
            if ("AVAILABLE".equals(state)) continue;
            if ("HELD".equals(state) && currentSet.contains(row.getKey())) continue;
            throw new ResponseStatusException(CONFLICT,"One or more selected seats are no longer available.");
        }

        for (Long oldSeat:current) {
            if (requestedSet.contains(oldSeat)) continue;
            db.update("UPDATE screening_seat SET state='AVAILABLE' WHERE screening_id=? AND seat_id=? AND state='HELD'",
                screeningId,oldSeat);
            db.update("UPDATE hold_line SET status='RELEASED' WHERE hold_id=? AND seat_id=? AND status='ACTIVE'",
                holdId,oldSeat);
        }
        for (Long newSeat:ids) {
            if (currentSet.contains(newSeat)) continue;
            db.update("INSERT INTO hold_line(hold_id,screening_id,screen_id,seat_id,price,status) SELECT ?,?,?,?,seat_price(s,a),'ACTIVE' FROM screening s JOIN seat a USING(screen_id) WHERE s.screening_id=? AND a.seat_id=?",
                holdId,screeningId,show.screenId(),newSeat,screeningId,newSeat);
            if (db.update("UPDATE screening_seat SET state='HELD' WHERE screening_id=? AND seat_id=? AND state='AVAILABLE'",
                screeningId,newSeat)!=1)
                throw new ResponseStatusException(CONFLICT,"A selected seat was just taken.");
        }
        List<String> labels=db.queryForList(
            "SELECT seat.label FROM hold_line line JOIN seat ON seat.seat_id=line.seat_id "
            +"WHERE line.hold_id=? AND line.status='ACTIVE' ORDER BY seat.label",String.class,holdId);
        List<Long> seatIds=db.queryForList(
            "SELECT seat_id FROM hold_line WHERE hold_id=? AND status='ACTIVE' ORDER BY seat_id",Long.class,holdId);
        return new HoldResult(holdId,expiry,db.queryForObject("SELECT sum(price) FROM hold_line WHERE hold_id=? AND status='ACTIVE'",BigDecimal.class,holdId),labels,seatIds,false);
    }

    private void expireHold(long holdId) {
        db.update("""
            UPDATE screening_seat inventory SET state='AVAILABLE'
            FROM hold_line line
            WHERE line.hold_id=? AND line.screening_id=inventory.screening_id
              AND line.seat_id=inventory.seat_id AND line.status='ACTIVE' AND inventory.state='HELD'
            """,holdId);
        db.update("UPDATE hold_line SET status='RELEASED' WHERE hold_id=? AND status='ACTIVE'",holdId);
        db.update("UPDATE seat_hold SET status='EXPIRED' WHERE hold_id=? AND status='ACTIVE'",holdId);
    }

    private void validateSeatIds(List<Long> ids) {
        if (ids==null || ids.isEmpty() || ids.size()>MAX_SEATS
                || ids.stream().anyMatch(id->id==null || id<=0)
                || ids.stream().distinct().count()!=ids.size())
            throw new ResponseStatusException(BAD_REQUEST,"Choose between 1 and 12 different seats.");
    }

    @Transactional
    public boolean release(long customerId,long holdId) {
        var owned=db.query(
            "SELECT screening_id FROM seat_hold WHERE hold_id=? AND owner_id=?",
            (rs,n)->rs.getLong(1),holdId,customerId);
        if (owned.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Seat hold was not found.");

        long screeningId=owned.getFirst();
        db.query("SELECT screening_id FROM screening WHERE screening_id=? FOR UPDATE",
            (rs,n)->rs.getLong(1),screeningId);
        expire(screeningId);

        var rows=db.query(
            "SELECT status FROM seat_hold WHERE hold_id=? AND owner_id=? FOR UPDATE",
            (rs,n)->rs.getString(1),holdId,customerId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Seat hold was not found.");
        String status=rows.getFirst();
        if ("EXPIRED".equals(status)) return true;
        if (!"ACTIVE".equals(status))
            throw new ResponseStatusException(CONFLICT,"This seat hold is no longer active.");

        db.update("""
            UPDATE screening_seat inventory SET state='AVAILABLE'
            FROM hold_line line WHERE line.hold_id=? AND line.screening_id=inventory.screening_id
              AND line.seat_id=inventory.seat_id AND inventory.state='HELD'
            """,holdId);
        db.update("UPDATE hold_line SET status='RELEASED' WHERE hold_id=? AND status='ACTIVE'",holdId);
        db.update("UPDATE seat_hold SET status='RELEASED' WHERE hold_id=?",holdId);
        return false;
    }

    private void expire(long screeningId) {
        db.update("""
            UPDATE screening_seat inventory SET state='AVAILABLE'
            WHERE inventory.screening_id=? AND inventory.state='HELD'
              AND EXISTS (SELECT 1 FROM hold_line line JOIN seat_hold hold ON hold.hold_id=line.hold_id
                WHERE line.screening_id=inventory.screening_id AND line.seat_id=inventory.seat_id
                  AND line.status='ACTIVE' AND hold.status='ACTIVE'
                  AND (hold.expires_at<=now() OR (SELECT starts_at FROM screening WHERE screening_id=inventory.screening_id)<=now()))
            """,screeningId);
        db.update("""
            UPDATE hold_line SET status='RELEASED' WHERE screening_id=? AND status='ACTIVE'
              AND hold_id IN (SELECT hold_id FROM seat_hold WHERE screening_id=? AND status='ACTIVE'
                AND (expires_at<=now() OR (SELECT starts_at FROM screening WHERE screening_id=?)<=now()))
            """,screeningId,screeningId,screeningId);
        db.update("""
            UPDATE seat_hold SET status='EXPIRED' WHERE screening_id=? AND status='ACTIVE'
              AND (expires_at<=now() OR (SELECT starts_at FROM screening WHERE screening_id=?)<=now())
            """,screeningId,screeningId);
    }

    private record Show(long screenId,BigDecimal price) {}
    private record HoldState(String status,OffsetDateTime expiresAt,OffsetDateTime startsAt) {}
    public record HoldResult(long holdId,OffsetDateTime expiresAt,BigDecimal total,List<String> seats,List<Long> seatIds,boolean expired) {}
}
