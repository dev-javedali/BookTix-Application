package com.booktix.security;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class AccountUserDetailsService implements UserDetailsService {

    private final JdbcTemplate jdbcTemplate;

    public AccountUserDetailsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        List<AccountPrincipal> accounts = jdbcTemplate.query("""
            SELECT account_id, email, password_hash, role
            FROM account a
            WHERE email_key = ?
              AND status = 'ACTIVE'
              AND (
                  role = 'CUSTOMER'
                  OR EXISTS (
                      SELECT 1
                      FROM admin ad
                      WHERE ad.account_id = a.account_id
                        AND ad.admin_type = a.role
                        AND ad.status = 'ACTIVE'
                  )
              )
            """, (rs, rowNum) -> new AccountPrincipal(
            rs.getLong("account_id"),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getString("role")
        ), email.trim().toLowerCase(java.util.Locale.ROOT));

        if (accounts.isEmpty()) {
            throw new UsernameNotFoundException("Account not found");
        }
        return accounts.getFirst();
    }

    public AccountPrincipal loadByAccountId(long accountId) {
        List<AccountPrincipal> accounts = jdbcTemplate.query("""
            SELECT account_id, email, password_hash, role
            FROM account a
            WHERE account_id = ?
              AND status = 'ACTIVE'
              AND (
                  role = 'CUSTOMER'
                  OR EXISTS (
                      SELECT 1
                      FROM admin ad
                      WHERE ad.account_id = a.account_id
                        AND ad.admin_type = a.role
                        AND ad.status = 'ACTIVE'
                  )
              )
            """, (rs, rowNum) -> new AccountPrincipal(
            rs.getLong("account_id"),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getString("role")
        ), accountId);

        if (accounts.isEmpty()) {
            throw new UsernameNotFoundException("Account not found");
        }
        return accounts.getFirst();
    }
}
