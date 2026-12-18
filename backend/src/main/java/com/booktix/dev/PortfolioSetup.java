package com.booktix.dev;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PortfolioSetup implements ApplicationRunner {
    private final JdbcTemplate db;
    private final String invitations;

    public PortfolioSetup(JdbcTemplate db, @Value("${BOOKTIX_DEMO_INVITES:}") String invitations) {
        this.db = db;
        this.invitations = invitations;
    }

    @Transactional
    public void run(ApplicationArguments ignored) throws Exception {
        if (invitations.isBlank()) return;
        var hashes = invitations.split(",", -1);
        if (hashes.length != 4 || java.util.Arrays.stream(hashes).distinct().count() != 4
                || java.util.Arrays.stream(hashes).anyMatch(h -> !h.matches("[a-f0-9]{64}"))) {
            throw new IllegalArgumentException("Provide four distinct invitation digests");
        }
        db.execute("SELECT pg_advisory_xact_lock(72645812)");
        for (String file : new String[]{"branches","schedule"}) {
            db.execute(new ClassPathResource("demo/"+file+".sql").getContentAsString(StandardCharsets.UTF_8));
        }
        invite("superadmin","Javed Ali",null,hashes[0]);
        invite("karachi.admin","Aijaz Ali","Karachi",hashes[1]);
        invite("lahore.admin","Ali Nawaz","Lahore",hashes[2]);
        invite("islamabad.admin","Tariq Ali","Islamabad",hashes[3]);
    }

    private void invite(String local, String name, String city, String hash) {
        String role = city == null ? "SUPER_ADMIN" : "BRANCH_ADMIN";
        String email = local+"@booktix.demo";
        var ids = db.queryForList("""
            INSERT INTO account(email,email_key,role,password_hash,status)
            VALUES(?,?,?,'!','PENDING') ON CONFLICT(email_key) DO NOTHING RETURNING account_id
            """, Long.class,email,email,role);
        if (ids.isEmpty()) {
            var existing = db.queryForList("""
                SELECT a.account_id FROM account a JOIN admin d USING(account_id)
                WHERE a.email_key=? AND a.role=? AND d.demo_identity AND d.admin_type=a.role
                """,Long.class,email,role);
            if (existing.size()!=1) throw new IllegalStateException("Demo identity conflicts with an existing account");
            db.update("""
                UPDATE admin SET invite_digest=?, invite_expires_at=now()+interval '24 hours'
                WHERE account_id=? AND status='PENDING' AND invite_digest IS DISTINCT FROM ?
                """, HexFormat.of().parseHex(hash),existing.getFirst(),HexFormat.of().parseHex(hash));
            return;
        }
        long id = ids.getFirst();
        db.update("""
            INSERT INTO admin(account_id,admin_type,status,display_name,demo_identity,invite_digest,invite_expires_at)
            VALUES(?,?,'PENDING',?,true,?,now()+interval '24 hours')
            """,id,role,name,HexFormat.of().parseHex(hash));
        if (city!=null) {
            long branch=db.queryForObject("""
                SELECT branch_id FROM cinema_branch WHERE portfolio_demo AND name=? AND status='ACTIVE'
                """,Long.class,"BookTix "+city);
            db.update("INSERT INTO admin_assignment(admin_id,branch_id,status) VALUES(?,?,'ACTIVE')",id,branch);
        }
        db.update("INSERT INTO audit_event(action,target_type,target_id,outcome) VALUES('DEMO_INVITE','ADMIN',?,'SUCCESS')",
                  Long.toString(id));
    }
}
