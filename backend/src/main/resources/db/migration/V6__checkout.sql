-- Legacy bookings and future transfers need not originate in customer checkout.
ALTER TABLE booking
    ADD COLUMN hold_id bigint UNIQUE,
    ADD FOREIGN KEY (hold_id, screening_id) REFERENCES seat_hold(hold_id, screening_id),
    ADD COLUMN cancellation_cutoff_minutes integer CHECK (cancellation_cutoff_minutes >= 0);
