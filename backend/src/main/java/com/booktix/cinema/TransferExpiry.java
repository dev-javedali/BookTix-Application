package com.booktix.cinema;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class TransferExpiry {
    private final JdbcTemplate db;

    TransferExpiry(JdbcTemplate db) {
        this.db=db;
    }

    // The confirmation transaction checks the exact deadline independently of this sweep.
    @Scheduled(fixedDelay=30000, initialDelay=30000)
    public void expire() {
        db.update("""
                WITH expired AS (
                    UPDATE city_transfer SET status='EXPIRED' WHERE status IN ('APPROVED','PENDING')
                    AND deadline<=clock_timestamp() RETURNING transfer_id,customer_id
                )
                INSERT INTO notification(customer_id,event_type,payload)
                SELECT customer_id,'TRANSFER_EXPIRED',jsonb_build_object('message',
                    'Transfer #' || transfer_id || ' expired. No replacement was issued.') FROM expired
                """);
    }
}
