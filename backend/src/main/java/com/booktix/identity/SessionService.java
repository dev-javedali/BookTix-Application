package com.booktix.identity;

import com.booktix.identity.IdentityDtos.SessionInfo;
import com.booktix.security.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class SessionService {

    public static final String SESSION_RECORD_ID = "BOOKTIX_SESSION_RECORD_ID";
    private static final int SESSION_TIMEOUT_SECONDS = 30 * 60;

    private final JdbcTemplate jdbcTemplate;

    public SessionService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long create(long accountId, HttpServletRequest request, HttpSession httpSession) {
        String userAgent = request.getHeader("User-Agent");
        String browser = truncate(userAgent == null ? "Unknown" : userAgent, 255);
        String device = userAgent != null && userAgent.toLowerCase(java.util.Locale.ROOT).contains("mobile")
            ? "Mobile"
            : "Desktop";
        Long sessionId = jdbcTemplate.queryForObject("""
            INSERT INTO session (
                account_id, last_activity_at, expires_at, device, browser, approximate_location
            )
            VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '30 minutes', ?, ?, 'Unknown')
            RETURNING session_id
            """, Long.class, accountId, device, browser);
        if (sessionId == null) {
            throw new IllegalStateException("Could not create session metadata");
        }
        jdbcTemplate.update("""
            INSERT INTO notification(customer_id,event_type,payload)
            SELECT ?, 'UNFAMILIAR_LOGIN', jsonb_build_object('message',?::text)
            WHERE EXISTS (SELECT 1 FROM customer WHERE account_id=?)
              AND EXISTS (SELECT 1 FROM session WHERE account_id=? AND session_id<>?)
              AND NOT EXISTS (SELECT 1 FROM session WHERE account_id=? AND session_id<>? AND browser=?)
            """, accountId, "Sign-in from an unfamiliar browser on " + device
                + ". If this was not you, sign out other sessions.", accountId,accountId,sessionId,accountId,sessionId,browser);
        httpSession.setMaxInactiveInterval(SESSION_TIMEOUT_SECONDS);
        httpSession.setAttribute(SESSION_RECORD_ID, sessionId);
        return sessionId;
    }

    public boolean touch(HttpSession httpSession, AccountPrincipal principal) {
        Object recordId = httpSession.getAttribute(SESSION_RECORD_ID);
        if (!(recordId instanceof Long sessionId)) {
            return false;
        }
        return jdbcTemplate.update("""
            UPDATE session s
            SET last_activity_at = CURRENT_TIMESTAMP,
                expires_at = CURRENT_TIMESTAMP + INTERVAL '30 minutes'
            FROM account a
            WHERE s.session_id = ?
              AND s.account_id = ?
              AND s.revoked_at IS NULL
              AND s.expires_at > CURRENT_TIMESTAMP
              AND a.account_id = s.account_id
              AND a.status = 'ACTIVE'
              AND a.role = ?
              AND (
                  a.role = 'CUSTOMER'
                  OR EXISTS (
                      SELECT 1
                      FROM admin ad
                      WHERE ad.account_id = a.account_id
                        AND ad.admin_type = a.role
                        AND ad.status = 'ACTIVE'
                  )
              )
            """, sessionId, principal.accountId(), principal.role()) == 1;
    }

    public void revokeCurrent(HttpSession httpSession) {
        Object recordId = httpSession.getAttribute(SESSION_RECORD_ID);
        if (recordId instanceof Long sessionId) {
            jdbcTemplate.update("""
                UPDATE session
                SET revoked_at = CURRENT_TIMESTAMP
                WHERE session_id = ?
                  AND revoked_at IS NULL
                """, sessionId);
        }
    }

    public int revokeOthers(long accountId, long currentSessionId) {
        return jdbcTemplate.update("""
            UPDATE session
            SET revoked_at = CURRENT_TIMESTAMP
            WHERE account_id = ?
              AND session_id <> ?
              AND revoked_at IS NULL
              AND expires_at > CURRENT_TIMESTAMP
            """, accountId, currentSessionId);
    }

    public List<SessionInfo> list(long accountId, long currentSessionId) {
        return jdbcTemplate.query("""
            SELECT session_id, login_at, last_activity_at, expires_at,
                   device, browser, approximate_location
            FROM session
            WHERE account_id = ?
              AND revoked_at IS NULL
              AND expires_at > CURRENT_TIMESTAMP
            ORDER BY last_activity_at DESC NULLS LAST, login_at DESC
            """, (rs, rowNum) -> mapSession(rs, currentSessionId), accountId);
    }

    public Long currentSessionId(HttpSession httpSession) {
        Object value = httpSession.getAttribute(SESSION_RECORD_ID);
        return value instanceof Long sessionId ? sessionId : null;
    }

    private SessionInfo mapSession(ResultSet rs, long currentSessionId) throws SQLException {
        return new SessionInfo(
            rs.getLong("session_id"),
            rs.getObject("login_at", java.time.OffsetDateTime.class),
            rs.getObject("last_activity_at", java.time.OffsetDateTime.class),
            rs.getObject("expires_at", java.time.OffsetDateTime.class),
            rs.getString("device"),
            rs.getString("browser"),
            rs.getString("approximate_location"),
            rs.getLong("session_id") == currentSessionId
        );
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
