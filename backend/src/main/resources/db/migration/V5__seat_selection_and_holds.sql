CREATE INDEX idx_seat_hold_owner_status_expiry ON seat_hold(owner_id,status,expires_at DESC);
CREATE INDEX idx_seat_hold_expiry ON seat_hold(screening_id,expires_at) WHERE status='ACTIVE';
CREATE INDEX idx_hold_line_hold_status ON hold_line(hold_id,status);
