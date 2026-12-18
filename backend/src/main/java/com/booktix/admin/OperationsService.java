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
              (SELECT count(*) FROM account WHERE status='ACTIVE') AS active_accounts
            """);
        List<Map<String, Object>> branches = jdbc.queryForList("""
            SELECT b.branch_id,b.name,c.name AS city,b.status,
              (SELECT count(*) FROM booking bk JOIN screening sh USING(screening_id)
                 JOIN screen sc USING(screen_id) WHERE sc.branch_id=b.branch_id
                 AND bk.status='CONFIRMED') AS confirmed_bookings,
              (SELECT coalesce(sum(p.amount),0) FROM payment p JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc USING(screen_id)
                 WHERE sc.branch_id=b.branch_id AND p.status='SUCCESS') AS successful_payment_total,
              (SELECT count(*) FROM screening_seat ss JOIN screening sh USING(screening_id)
                 JOIN screen sc USING(screen_id) WHERE sc.branch_id=b.branch_id) AS inventory_seats,
              (SELECT count(*) FROM booking_seat bs JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc USING(screen_id)
                 WHERE sc.branch_id=b.branch_id AND bs.status='ACTIVE') AS occupied_seats
            FROM cinema_branch b JOIN city c USING(city_id)
            ORDER BY c.name,b.name
            """);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totals", totals);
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
                 JOIN screen sc USING(screen_id) WHERE sc.branch_id=b.branch_id
                 AND bk.status='CONFIRMED') AS confirmed_bookings,
              (SELECT coalesce(sum(p.amount),0) FROM payment p JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc USING(screen_id)
                 WHERE sc.branch_id=b.branch_id AND p.status='SUCCESS') AS successful_sales,
              (SELECT count(*) FROM screening_seat ss JOIN screening sh USING(screening_id)
                 JOIN screen sc USING(screen_id) WHERE sc.branch_id=b.branch_id) AS inventory_seats,
              (SELECT count(*) FROM booking_seat bs JOIN booking bk USING(booking_id)
                 JOIN screening sh USING(screening_id) JOIN screen sc USING(screen_id)
                 WHERE sc.branch_id=b.branch_id AND bs.status='ACTIVE') AS occupied_seats
            FROM cinema_branch b JOIN city c USING(city_id)
            WHERE b.branch_id=?
            """, branchId);
        return Map.of("branch", totals);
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
