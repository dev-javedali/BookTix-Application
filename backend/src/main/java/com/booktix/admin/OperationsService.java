package com.booktix.admin;

import com.booktix.security.AccountPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationsService {
    private final JdbcTemplate jdbc;

    public OperationsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(AccountPrincipal actor) {
        requireSuperAdmin(actor);
        Map<String, Object> totals = jdbc.queryForMap("""
            SELECT
              (SELECT count(*) FROM booking) AS bookings,
              (SELECT count(*) FROM booking WHERE status='CONFIRMED') AS confirmed_bookings,
              (SELECT coalesce(sum(amount),0) FROM payment WHERE status='SUCCESS') AS successful_payments,
              (SELECT count(*) FROM cinema_branch WHERE status='ACTIVE') AS active_branches,
              (SELECT count(*) FROM account WHERE status='ACTIVE') AS active_accounts,
              (SELECT count(*) FROM account WHERE role='CUSTOMER' AND status='ACTIVE') AS customers,
              (SELECT count(*) FROM admin WHERE status='ACTIVE') AS administrators,
              (SELECT count(*) FROM booking WHERE status='CANCELLED') AS cancellations,
              (SELECT count(*) FROM city_transfer WHERE status='PENDING') AS pending_transfers,
              (SELECT count(*) FROM support_ticket WHERE status='OPEN') AS open_tickets,
              (SELECT coalesce(sum(amount),0) FROM refund WHERE status='SUCCESS') AS refunds,
              (SELECT coalesce(sum(amount),0) FROM payment WHERE status='SUCCESS') -
              (SELECT coalesce(sum(amount),0) FROM refund WHERE status='SUCCESS') AS net_revenue
            """);
        List<Map<String, Object>> branches = jdbc.queryForList("""
            SELECT b.branch_id,b.name,c.name AS city,b.status,
              (SELECT count(*) FROM booking bk JOIN screening sh USING(screening_id)
                 JOIN screen sc ON sc.screen_id=sh.screen_id WHERE sc.branch_id=b.branch_id
                 AND bk.status='CONFIRMED') AS confirmed_bookings,
              (SELECT coalesce(sum(p.amount),0) FROM payment p JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc ON sc.screen_id=sh.screen_id
                 WHERE sc.branch_id=b.branch_id AND p.status='SUCCESS') AS successful_payment_total,
              (SELECT count(*) FROM screening_seat ss JOIN screening sh USING(screening_id)
                 JOIN screen sc ON sc.screen_id=sh.screen_id WHERE sc.branch_id=b.branch_id) AS inventory_seats,
              (SELECT count(*) FROM booking_seat bs JOIN booking bk USING(booking_id)
                 JOIN screening sh ON sh.screening_id=bk.screening_id JOIN screen sc ON sc.screen_id=sh.screen_id
                 WHERE sc.branch_id=b.branch_id AND bs.status='ACTIVE') AS occupied_seats
            FROM cinema_branch b JOIN city c USING(city_id)
            ORDER BY c.name,b.name
            """);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totals", totals);
        result.put("movies", performance(null));
        result.put("trend",jdbc.queryForList("""
            SELECT to_char(created_at AT TIME ZONE 'Asia/Karachi','YYYY-MM-DD') AS label, count(*) AS count
            FROM booking WHERE created_at>=now()-interval '30 days' GROUP BY 1 ORDER BY 1 DESC
            """));
        result.put("branches", branches);
        result.put("service", serviceStatus());
        result.put("backup", backupStatus(actor));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> branchReport(AccountPrincipal actor, long branchId) {
        requireBranch(actor, branchId);
        Map<String, Object> totals = jdbc.queryForMap("""
            SELECT b.branch_id,b.name,c.name AS city,
              (SELECT count(*) FROM booking bk JOIN screening sh USING(screening_id)
                 JOIN screen sc ON sc.screen_id=sh.screen_id WHERE sc.branch_id=b.branch_id
                 AND bk.status='CONFIRMED') AS confirmed_bookings,
              (SELECT coalesce(sum(p.amount),0) FROM payment p JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc ON sc.screen_id=sh.screen_id
                 WHERE sc.branch_id=b.branch_id AND p.status='SUCCESS') AS successful_sales,
              (SELECT count(*) FROM screening_seat ss JOIN screening sh USING(screening_id)
                 JOIN screen sc ON sc.screen_id=sh.screen_id WHERE sc.branch_id=b.branch_id) AS inventory_seats,
              (SELECT count(*) FROM booking_seat bs JOIN booking bk USING(booking_id)
                 JOIN screening sh ON sh.screening_id=bk.screening_id JOIN screen sc ON sc.screen_id=sh.screen_id
                 WHERE sc.branch_id=b.branch_id AND bs.status='ACTIVE') AS occupied_seats
            FROM cinema_branch b JOIN city c USING(city_id)
            WHERE b.branch_id=?
            """, branchId);
        return Map.of("branch", totals, "movies",performance(branchId),
            "summary",jdbc.queryForMap("""
                WITH shows AS (SELECT s.* FROM screening s JOIN screen sc USING(screen_id) WHERE sc.branch_id=?)
                SELECT (SELECT count(*) FROM shows WHERE starts_at>now() AND status IN ('ACTIVE','SCHEDULED')) AS upcoming,
                  (SELECT count(*) FROM screening_seat JOIN shows USING(screening_id)
                     WHERE starts_at>now() AND status IN ('ACTIVE','SCHEDULED') AND state='AVAILABLE') AS available,
                  (SELECT count(*) FROM booking JOIN shows USING(screening_id) WHERE booking.status='CANCELLED') AS cancelled,
                  (SELECT coalesce(sum(amount),0) FROM payment p JOIN booking USING(booking_id)
                     JOIN shows USING(screening_id) WHERE p.status='SUCCESS'
                     AND (recorded_at AT TIME ZONE 'Asia/Karachi')::date=(now() AT TIME ZONE 'Asia/Karachi')::date) AS today_pkr
                """,branchId),
            "orders",jdbc.queryForList("""
                SELECT b.booking_id,m.title,b.total,b.status FROM booking b JOIN screening s USING(screening_id)
                JOIN screen r USING(screen_id) JOIN movie m USING(movie_id)
                WHERE r.branch_id=? ORDER BY b.created_at DESC LIMIT 25
                """,branchId),
            "scans",jdbc.queryForList("""
                SELECT scan_id,result,scanned_at FROM admission_scan JOIN screening USING(screening_id)
                JOIN screen USING(screen_id) WHERE branch_id=? ORDER BY scanned_at DESC LIMIT 20
                """,branchId),
            "activity",jdbc.queryForList("""
                SELECT action,event_at FROM audit_event WHERE target_type='BRANCH' AND target_id=?
                ORDER BY event_at DESC LIMIT 20
                """,Long.toString(branchId)));
    }

    private List<Map<String,Object>> performance(Long branch) {
        return jdbc.queryForList("""
            SELECT m.title AS label,count(*) AS count FROM booking b JOIN screening s USING(screening_id)
            JOIN screen r USING(screen_id) JOIN movie m USING(movie_id)
            WHERE b.status IN ('CONFIRMED','COMPLETED') AND (?::bigint IS NULL OR r.branch_id=?)
            GROUP BY m.movie_id,m.title ORDER BY count(*) DESC LIMIT 10
            """,branch,branch);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> audit(AccountPrincipal actor, int limit) {
        requireSuperAdmin(actor);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return jdbc.queryForList("""
            SELECT e.entry_id,e.actor_id,a.email AS actor_email,e.action,e.target_type,
                   e.target_id,e.outcome,e.reason,e.event_at
            FROM audit_event e
            LEFT JOIN account a ON a.account_id=e.actor_id
            ORDER BY e.event_at DESC,e.entry_id DESC
            LIMIT ?
            """, safeLimit);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> serviceStatus() {
        Map<String, Object> state = jdbc.queryForMap("""
            SELECT enabled,message,updated_at FROM maintenance_state WHERE singleton=true
            """);
        return Map.of("maintenance", state);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> backupStatus(AccountPrincipal actor) {
        requireSuperAdmin(actor);
        return backupStatusSnapshot();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> backupStatusSnapshot() {
        List<Map<String, Object>> latestAttempt = jdbc.queryForList("""
            SELECT backup_id,job_type,created_at,result,verified_at,sha256,size_bytes,failure_reason
            FROM backup ORDER BY created_at DESC,backup_id DESC LIMIT 1
            """);
        List<Map<String, Object>> latestSuccess = jdbc.queryForList("""
            SELECT backup_id,job_type,created_at,result,verified_at,sha256,size_bytes
            FROM backup WHERE result='SUCCESS'
            ORDER BY verified_at DESC NULLS LAST,created_at DESC LIMIT 1
            """);
        List<Map<String, Object>> latestRestore = jdbc.queryForList("""
            SELECT test_id,backup_id,tested_at,result,notes,duration_ms,verified_at
            FROM restore_test ORDER BY tested_at DESC,test_id DESC LIMIT 1
            """);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lastAttempt", latestAttempt.isEmpty() ? null : latestAttempt.get(0));
        result.put("lastSuccessful", latestSuccess.isEmpty() ? null : latestSuccess.get(0));
        result.put("lastRestoreTest", latestRestore.isEmpty() ? null : latestRestore.get(0));
        return result;
    }

    @Transactional
    public Map<String, Object> setMaintenance(AccountPrincipal actor, boolean enabled, String message) {
        requireSuperAdmin(actor);
        String safeMessage = message == null || message.isBlank()
            ? "BookTix is temporarily under maintenance." : message.trim();
        jdbc.update("""
            UPDATE maintenance_state
            SET enabled=?,message=?,updated_by=?,updated_at=now()
            WHERE singleton=true
            """, enabled, safeMessage, actor.accountId());
        jdbc.update("""
            INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome,event_at,reason)
            VALUES (?,?,'SYSTEM','maintenance',?,now(),?)
            """, actor.accountId(), enabled ? "MAINTENANCE_ENABLED" : "MAINTENANCE_DISABLED",
            "SUCCESS", safeMessage);
        return serviceStatus();
    }

    private void requireSuperAdmin(AccountPrincipal actor) {
        if (actor == null || !"SUPER_ADMIN".equals(actor.role())) {
            throw new AccessDeniedException("Super Admin role is required");
        }
    }

    private void requireBranch(AccountPrincipal actor, long branchId) {
        if (actor == null) throw new AccessDeniedException("Administrator access is required");
        if ("SUPER_ADMIN".equals(actor.role())) return;
        if (!"BRANCH_ADMIN".equals(actor.role())) {
            throw new AccessDeniedException("Branch assignment is required");
        }
        Integer count = jdbc.queryForObject("""
            SELECT count(*) FROM admin_assignment
            WHERE admin_id=? AND branch_id=? AND status='ACTIVE' AND revoked_at IS NULL
            """, Integer.class, actor.accountId(), branchId);
        if (count == null || count != 1) {
            throw new AccessDeniedException("Branch assignment is required");
        }
    }
}
