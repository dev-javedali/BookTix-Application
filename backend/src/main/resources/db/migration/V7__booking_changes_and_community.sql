ALTER TABLE booking ADD COLUMN cancellation_policy_id bigint REFERENCES policy(policy_id);
ALTER TABLE movie_review ADD COLUMN booking_id bigint UNIQUE,
    ADD FOREIGN KEY (booking_id,customer_id) REFERENCES booking(booking_id,customer_id),
    ADD COLUMN hidden boolean NOT NULL DEFAULT false;
ALTER TABLE audit_event ADD COLUMN reason text;
ALTER TABLE transfer_review ADD COLUMN request_reason text;
ALTER TABLE support_ticket ADD COLUMN subject varchar(160);
CREATE UNIQUE INDEX uq_open_transfer ON city_transfer(root_booking_id)
    WHERE status IN ('PENDING','APPROVED');
CREATE UNIQUE INDEX uq_pending_report ON review_report(review_id,reporter_id) WHERE status='PENDING';
CREATE INDEX idx_ticket_thread ON support_reply(support_id,reply_id);
CREATE INDEX idx_booking_root ON booking(root_booking_id);

-- A replacement inherits the original payment. Only the difference changes hands.
CREATE FUNCTION booking_balance(id bigint) RETURNS numeric LANGUAGE sql STABLE AS $$
    SELECT coalesce(sum(p.amount - coalesce((SELECT sum(r.amount) FROM refund r
        WHERE r.payment_id=p.payment_id AND r.status='SUCCESS'),0)),0)
    FROM booking b JOIN payment p ON p.booking_id IN (b.booking_id,b.root_booking_id)
    WHERE b.booking_id=id AND p.status='SUCCESS'
$$;

CREATE VIEW booking_terms AS
SELECT b.booking_id,b.customer_id,b.screening_id,b.root_booking_id,b.status,b.total,
       s.starts_at,s.movie_id,h.branch_id,h.city_id,p.policy_id,
       s.starts_at - p.cutoff_minutes * interval '1 minute' AS cancel_until,
       s.starts_at - x.cutoff_minutes * interval '1 minute' AS transfer_until,
       s.status IN ('ACTIVE','SCHEDULED') AND b.status='CONFIRMED'
       AND b.total=booking_balance(b.booking_id)
       AND EXISTS (SELECT 1 FROM booking_seat l WHERE l.booking_id=b.booking_id AND l.status='ACTIVE')
       AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.booking_id=b.booking_id
          AND (t.status<>'VALID' OR t.used_at IS NOT NULL)) AS changeable
FROM booking b JOIN screening s USING(screening_id) JOIN screen r USING(screen_id)
JOIN cinema_branch h USING(branch_id)
LEFT JOIN LATERAL (SELECT policy_id,version,cutoff_minutes FROM policy
    WHERE branch_id=h.branch_id AND policy_type='CANCELLATION' AND decision='APPROVED'
    AND effective_at<=clock_timestamp() AND cutoff_minutes IS NOT NULL ORDER BY version DESC LIMIT 1) p ON true
LEFT JOIN policy x ON x.branch_id=h.branch_id AND x.version=p.version AND x.policy_type='TRANSFER'
    AND x.decision='APPROVED' AND x.effective_at<=clock_timestamp();
