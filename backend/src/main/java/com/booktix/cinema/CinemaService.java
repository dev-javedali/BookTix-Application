package com.booktix.cinema;

import static org.springframework.http.HttpStatus.*;

import com.booktix.cinema.CinemaController.*;
import com.booktix.security.AccountPrincipal;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@Service
@Transactional
public class CinemaService {
    private final JdbcTemplate db;

    public CinemaService(JdbcTemplate db) {
        this.db = db;
    }

    void require(AccountPrincipal actor, String role) {
        if (actor == null
                || !role.equals(actor.role())
                || db.queryForList(
                                """
                                SELECT a.account_id FROM account a JOIN admin d USING(account_id)
                                WHERE a.account_id=? AND a.role=? AND d.admin_type=a.role
                                  AND a.status='ACTIVE' AND d.status='ACTIVE' FOR SHARE OF a,d
                                """,
                                actor.accountId(),
                                role)
                        .isEmpty()) {
            throw denied();
        }
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(FORBIDDEN, "Access denied");
    }

    private void check(boolean ok, String message) {
        if (!ok) throw new ResponseStatusException(CONFLICT, message);
    }

    private void access(AccountPrincipal actor, long branch, boolean global, Long revision) {
        require(actor, global ? "SUPER_ADMIN" : "BRANCH_ADMIN");
        var rows =
                db.queryForList(
                        "SELECT revision,status FROM cinema_branch WHERE branch_id=? "
                                + (revision == null ? "FOR SHARE" : "FOR UPDATE"),
                        branch);
        if (rows.isEmpty()
                || (!global
                        && db.queryForList(
                                        """
                                        SELECT assignment_id FROM admin_assignment
                                        WHERE admin_id=? AND branch_id=? AND status='ACTIVE' AND revoked_at IS NULL FOR SHARE
                                        """,
                                        actor.accountId(),
                                        branch)
                                .isEmpty())) throw denied();
        if (revision != null) {
            check(global || "ACTIVE".equals(rows.getFirst().get("status")), "Branch unavailable");
            check(
                    revision.equals(rows.getFirst().get("revision")),
                    "Branch changed. Refresh and try again.");
            db.update("UPDATE cinema_branch SET revision=revision+1 WHERE branch_id=?", branch);
        }
    }

    long audit(AccountPrincipal actor, String action, String type, long id) {
        db.update(
                """
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome)
                VALUES (?,?,?,?,'SUCCESS')
                """,
                actor.accountId(),
                action,
                type,
                Long.toString(id));
        return id;
    }

    public Map<String, ?> overview(AccountPrincipal actor) {
        boolean global = actor != null && "SUPER_ADMIN".equals(actor.role());
        require(actor, global ? "SUPER_ADMIN" : "BRANCH_ADMIN");
        return Map.of(
                "branches",
                db.queryForList(
                        """
                        SELECT b.branch_id,b.name,b.city_id,c.name AS city,b.address,b.status,b.revision
                        FROM cinema_branch b JOIN city c USING(city_id)
                        WHERE ? OR EXISTS (SELECT 1 FROM admin_assignment a WHERE a.admin_id=?
                            AND a.branch_id=b.branch_id AND a.status='ACTIVE' AND a.revoked_at IS NULL)
                        ORDER BY c.name,b.name,b.branch_id
                        """,
                        global,
                        actor.accountId()),
                "cities",
                global
                        ? db.queryForList(
                                "SELECT city_id,name FROM city WHERE status='ACTIVE' ORDER BY name")
                        : List.of(),
                "staff",
                global
                        ? db.queryForList(
                                """
                                SELECT a.account_id,a.email,d.status FROM account a JOIN admin d USING(account_id)
                                WHERE a.role='BRANCH_ADMIN' AND d.admin_type=a.role AND d.status IN ('ACTIVE','PENDING')
                                    AND a.status=d.status ORDER BY a.email
                                """)
                        : List.of());
    }

    public Map<String, ?> details(AccountPrincipal actor, long branch) {
        boolean global = actor != null && "SUPER_ADMIN".equals(actor.role());
        access(actor, branch, global, null);
        return Map.of(
                "branch",
                        db.queryForMap(
                                "SELECT branch_id,city_id,name,address,status,revision FROM"
                                    + " cinema_branch WHERE branch_id=?",
                                branch),
                "assigned",
                        global
                                ? db.queryForList(
                                        """
                                        SELECT admin_id FROM admin_assignment WHERE branch_id=? AND status='ACTIVE' AND revoked_at IS NULL
                                        """,
                                        Long.class,
                                        branch)
                                : List.of(),
                "movies",
                        db.queryForList(
                                """
                                SELECT m.movie_id,m.title,m.duration_min,coalesce(b.enabled,true) AS enabled,coalesce(b.description,m.description) AS description
                                FROM movie m LEFT JOIN branch_movie b ON b.movie_id=m.movie_id AND b.branch_id=?
                                WHERE m.status='ACTIVE' ORDER BY m.title
                                """,
                                branch),
                "screens",
                        db.queryForList(
                                "SELECT screen_id,name FROM screen WHERE branch_id=? AND"
                                    + " status='ACTIVE' ORDER BY name",
                                branch),
                "seats",
                        db.queryForList(
                                """
                                SELECT s.seat_id,s.screen_id,s.label,s.seat_type,s.status FROM seat s JOIN screen r USING(screen_id) WHERE r.branch_id=? ORDER BY s.label
                                """,
                                branch),
                "shows",
                        db.queryForList(
                                """
                                SELECT s.screening_id,s.screen_id,s.movie_id,m.title,s.price,s.vip_price,s.premium_price,
                                    to_char(s.starts_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"') AS start
                                FROM screening s JOIN screen r USING(screen_id) JOIN movie m USING(movie_id)
                                WHERE r.branch_id=? AND s.status='SCHEDULED' AND s.starts_at>now() ORDER BY s.starts_at
                                """,
                                branch),
                "policies",
                        db.queryForList(
                                """
                                SELECT c.version,c.decision,c.cutoff_minutes AS cancellation,t.cutoff_minutes AS transfer
                                FROM policy c JOIN policy t USING(branch_id,version,decision)
                                WHERE c.branch_id=? AND c.policy_type='CANCELLATION' AND t.policy_type='TRANSFER'
                                ORDER BY c.version DESC
                                """,
                                branch));
    }

    public long city(AccountPrincipal actor, City input) {
        require(actor, "SUPER_ADMIN");
        return audit(
                actor,
                "CREATE_CITY",
                "CITY",
                db.queryForObject(
                        "INSERT INTO city(name) VALUES (?) RETURNING city_id",
                        Long.class,
                        input.name().strip()));
    }

    private void cityActive(long id) {
        check(
                !db.queryForList(
                                "SELECT city_id FROM city WHERE city_id=? AND status='ACTIVE' FOR"
                                    + " SHARE",
                                id)
                        .isEmpty(),
                "Select an active city");
    }

    public long create(AccountPrincipal actor, Branch b) {
        require(actor, "SUPER_ADMIN");
        cityActive(b.city());
        return audit(
                actor,
                "CREATE_BRANCH",
                "BRANCH",
                db.queryForObject(
                        """
                        INSERT INTO cinema_branch(city_id,name,address,status) VALUES (?,?,?,?) RETURNING branch_id
                        """,
                        Long.class,
                        b.city(),
                        b.name().strip(),
                        b.address().strip(),
                        b.active() ? "ACTIVE" : "INACTIVE"));
    }

    public long edit(AccountPrincipal actor, long branch, long revision, Branch b) {
        access(actor, branch, true, revision);
        cityActive(b.city());
        db.update(
                "UPDATE cinema_branch SET city_id=?,name=?,address=?,status=? WHERE branch_id=?",
                b.city(),
                b.name().strip(),
                b.address().strip(),
                b.active() ? "ACTIVE" : "INACTIVE",
                branch);
        return audit(actor, "EDIT_BRANCH", "BRANCH", branch);
    }

    public long staff(
            AccountPrincipal actor, long branch, long revision, long admin, boolean assigned) {
        access(actor, branch, true, revision);
        if (assigned) {
            check(
                    !db.queryForList(
                                    """
                                    SELECT account_id FROM account a JOIN admin d USING(account_id)
                                    WHERE account_id=? AND a.role='BRANCH_ADMIN' AND d.admin_type=a.role
                                    AND a.status='ACTIVE' AND d.status='ACTIVE' FOR SHARE
                                    """,
                                    admin)
                            .isEmpty(),
                    "Choose an active Branch Admin");
            return audit(
                    actor,
                    "ASSIGN",
                    "ASSIGNMENT",
                    db.queryForObject(
                            """
                            INSERT INTO admin_assignment(admin_id,branch_id) VALUES (?,?) RETURNING assignment_id
                            """,
                            Long.class,
                            admin,
                            branch));
        }
        var ids =
                db.queryForList(
                        """
                        UPDATE admin_assignment SET status='REVOKED',revoked_at=clock_timestamp()
                        WHERE branch_id=? AND admin_id=? AND status='ACTIVE' RETURNING assignment_id
                        """,
                        Long.class,
                        branch,
                        admin);
        check(!ids.isEmpty(), "Assignment no longer active");
        return audit(actor, "REVOKE", "ASSIGNMENT", ids.getFirst());
    }

    public long move(
            AccountPrincipal actor,
            long source,
            long revision,
            long admin,
            long destination,
            long destinationRevision) {
        require(actor, "SUPER_ADMIN");
        check(source != destination, "Choose a different branch");
        // Lock both branches in a fixed order before revoking the old assignment.
        db.queryForList(
                "SELECT branch_id FROM cinema_branch WHERE branch_id IN (?,?) ORDER BY branch_id"
                    + " FOR UPDATE",
                source,
                destination);
        staff(actor, source, revision, admin, false);
        return staff(actor, destination, destinationRevision, admin, true);
    }

    public long film(AccountPrincipal actor, long branch, long revision, long movie, Film input) {
        access(actor, branch, false, revision);
        check(
                db.update(
                                """
                                INSERT INTO branch_movie(branch_id,movie_id,description)
                                SELECT ?,movie_id,? FROM movie WHERE movie_id=? AND status='ACTIVE'
                                ON CONFLICT (branch_id,movie_id) DO UPDATE SET description=excluded.description
                                """,
                                branch,
                                input.description().strip(),
                                movie)
                        == 1,
                "Select an active movie");
        if(input.enabled()!=null) {
            if(!input.enabled()) check(db.queryForList("""
                SELECT 1 FROM screening s JOIN screen r USING(screen_id)
                WHERE r.branch_id=? AND s.movie_id=? AND s.status IN ('ACTIVE','SCHEDULED') AND s.ends_at>now()
                """,branch,movie).isEmpty(),"Cancel upcoming screenings before disabling this listing");
            db.update("UPDATE branch_movie SET enabled=? WHERE branch_id=? AND movie_id=?",input.enabled(),branch,movie);
        }
        return audit(actor, "EDIT_MOVIE_" + movie, "BRANCH", branch);
    }

    private void screenIn(long branch, long screen) {
        if (db.queryForList(
                        """
                        SELECT screen_id FROM screen WHERE branch_id=? AND screen_id=? AND status='ACTIVE' FOR UPDATE
                        """,
                        branch,
                        screen)
                .isEmpty()) throw denied();
    }

    public long screen(
            AccountPrincipal actor, long branch, long revision, Long screen, Screen input) {
        access(actor, branch, false, revision);
        if (screen == null) {
            return audit(
                    actor,
                    "CREATE_SCREEN",
                    "SCREEN",
                    db.queryForObject(
                            "INSERT INTO screen(branch_id,name) VALUES (?,?) RETURNING screen_id",
                            Long.class,
                            branch,
                            input.name().strip()));
        }
        screenIn(branch, screen);
        check(
                db.queryForList(
                                """
                                SELECT 1 FROM screening WHERE screen_id=? AND ends_at>now() AND status IN ('ACTIVE','SCHEDULED')
                                """,
                                screen)
                        .isEmpty(),
                "Cannot rename a screen with live or upcoming shows");
        db.update("UPDATE screen SET name=? WHERE screen_id=?", input.name().strip(), screen);
        return audit(actor, "RENAME_SCREEN", "SCREEN", screen);
    }

    public long seat(AccountPrincipal actor, long branch, long revision, long screen, Seat input) {
        access(actor, branch, false, revision);
        screenIn(branch, screen);
        long id =
                db.queryForObject(
                        """
                        INSERT INTO seat(screen_id,label,seat_type) VALUES (?,?,?) RETURNING seat_id
                        """,
                        Long.class,
                        screen,
                        input.label().strip(),
                        input.type().strip());
        db.update(
                """
                INSERT INTO screening_seat(screening_id,screen_id,seat_id)
                SELECT screening_id,screen_id,? FROM screening
                WHERE screen_id=? AND status='SCHEDULED' AND starts_at>now()
                """,
                id,
                screen);
        return audit(actor, "ADD_SEAT", "SEAT", id);
    }

    public long availability(
            AccountPrincipal actor, long branch, long revision, long seat, boolean blocked) {
        access(actor, branch, false, revision);
        if (db.queryForList(
                        """
                        SELECT seat_id FROM seat JOIN screen USING(screen_id)
                        WHERE branch_id=? AND seat_id=? FOR UPDATE
                        """,
                        branch,
                        seat)
                .isEmpty()) throw denied();
        var states =
                db.queryForList(
                        """
                        SELECT i.state FROM screening_seat i JOIN screening s USING(screening_id)
                        WHERE i.seat_id=? AND s.ends_at>now() AND s.status IN ('ACTIVE','SCHEDULED')
                        ORDER BY i.screening_id FOR UPDATE OF i
                        """,
                        String.class,
                        seat);
        check(!states.contains("HELD") && !states.contains("BOOKED"), "Seat held or booked");
        db.update("UPDATE seat SET status=? WHERE seat_id=?", blocked ? "BLOCKED" : "ACTIVE", seat);
        db.update(
                """
                UPDATE screening_seat i SET state=? FROM screening s WHERE s.screening_id=i.screening_id
                AND i.seat_id=? AND s.ends_at>now() AND s.status IN ('ACTIVE','SCHEDULED') AND i.state=?
                """,
                blocked ? "BLOCKED" : "AVAILABLE",
                seat,
                blocked ? "AVAILABLE" : "BLOCKED");
        return audit(actor, blocked ? "BLOCK_SEAT" : "UNBLOCK_SEAT", "SEAT", seat);
    }

    public long show(
            AccountPrincipal actor, long branch, long revision, long screen, Long id, Show input) {
        access(actor, branch, false, revision);
        screenIn(branch, screen);
        var durations =
                db.queryForList(
                        """
                        SELECT duration_min FROM movie WHERE movie_id=? AND status='ACTIVE' AND ?::timestamptz>now()
                        AND (release_date IS NULL OR release_date <= (now() AT TIME ZONE 'Asia/Karachi')::date)
                        AND NOT EXISTS(SELECT FROM branch_movie bm WHERE bm.branch_id=? AND bm.movie_id=movie.movie_id AND NOT bm.enabled)
                        FOR UPDATE
                        """,
                        Integer.class,
                        input.movie(),
                        input.start(),branch);
        check(!durations.isEmpty(), "Select an active movie and a future start time");
        var end = input.start().plusMinutes(durations.getFirst());
        if (id == null) {
            long created =
                    db.queryForObject(
                            """
                            INSERT INTO screening(movie_id,screen_id,starts_at,ends_at,price,premium_price,vip_price)
                            VALUES (?,?,?,?,?,?,?) RETURNING screening_id
                            """,
                            Long.class,
                            input.movie(),
                            screen,
                            input.start(),
                            end,
                            input.price(),input.premiumPrice(),input.vipPrice());
            check(
                    db.update(
                                    """
                                    INSERT INTO screening_seat(screening_id,screen_id,seat_id,state)
                                    SELECT ?,screen_id,seat_id,CASE WHEN status='ACTIVE' THEN 'AVAILABLE' ELSE 'BLOCKED' END
                                    FROM seat WHERE screen_id=?
                                    """,
                                    created,
                                    screen)
                            > 0,
                    "Add seats before scheduling");
            return audit(actor, "SCHEDULE", "SCREENING", created);
        }
        if (db.queryForList(
                        """
                        SELECT screening_id FROM screening WHERE screening_id=? AND screen_id=?
                        AND starts_at>now() AND status='SCHEDULED' FOR UPDATE
                        """,
                        id,
                        screen)
                .isEmpty()) throw denied();
        var states =
                db.queryForList(
                        """
                        SELECT state FROM screening_seat WHERE screening_id=? ORDER BY seat_id FOR UPDATE
                        """,
                        String.class,
                        id);
        check(
                !states.contains("HELD")
                        && !states.contains("BOOKED")
                        && db.queryForList("SELECT 1 FROM booking WHERE screening_id=?", id)
                                .isEmpty(),
                "Screening has reservations or booking history");
        db.update(
                "UPDATE screening SET movie_id=?,starts_at=?,ends_at=?,price=?,premium_price=?,vip_price=? WHERE"
                    + " screening_id=?",
                input.movie(),
                input.start(),
                end,
                input.price(),input.premiumPrice(),input.vipPrice(),
                id);
        return audit(actor, "RESCHEDULE", "SCREENING", id);
    }

    public long propose(AccountPrincipal actor, long branch, long revision, Cutoffs input) {
        access(actor, branch, false, revision);
        check(
                input.cancellation() > input.transfer(),
                "Cancellation must close earlier than transfer");
        int version =
                db.queryForObject(
                        "SELECT coalesce(max(version),0)+1 FROM policy WHERE branch_id=?",
                        Integer.class,
                        branch);
        db.update(
                """
                INSERT INTO policy(branch_id,version,policy_type,cutoff_minutes,decision)
                VALUES (?,?,'CANCELLATION',?,'PENDING'),(?,?,'TRANSFER',?,'PENDING')
                """,
                branch,
                version,
                input.cancellation(),
                branch,
                version,
                input.transfer());
        return audit(actor, "PROPOSE_V" + version, "BRANCH", branch);
    }

    public long decide(
            AccountPrincipal actor, long branch, long revision, int version, boolean approve) {
        access(actor, branch, true, revision);
        if (approve) {
            check(
                    !db.queryForList(
                                    """
                                    SELECT 1 FROM policy c JOIN policy t USING(branch_id,version,decision)
                                    WHERE c.branch_id=? AND c.version=? AND c.decision='PENDING'
                                    AND c.policy_type='CANCELLATION' AND t.policy_type='TRANSFER'
                                    AND c.cutoff_minutes>t.cutoff_minutes AND t.cutoff_minutes>=0
                                    AND NOT EXISTS (SELECT 1 FROM policy newer WHERE newer.branch_id=c.branch_id
                                        AND newer.policy_type='CANCELLATION' AND newer.decision='APPROVED'
                                        AND newer.version>c.version)
                                    FOR UPDATE OF c,t
                                    """,
                                    branch,
                                    version)
                            .isEmpty(),
                    "Review the deadline order and latest approved version");
        }
        check(
                db.update(
                                """
                                UPDATE policy SET decision=?,approved_by=?,effective_at=CASE WHEN ? THEN now() ELSE NULL END
                                WHERE branch_id=? AND version=? AND policy_type IN ('CANCELLATION','TRANSFER') AND decision='PENDING'
                                """,
                                approve ? "APPROVED" : "REJECTED",
                                approve ? actor.accountId() : null,
                                approve,
                                branch,
                                version)
                        == 2,
                "Policy pair is missing or already reviewed");
        return audit(actor, (approve ? "APPROVE_V" : "REJECT_V") + version, "BRANCH", branch);
    }
}
