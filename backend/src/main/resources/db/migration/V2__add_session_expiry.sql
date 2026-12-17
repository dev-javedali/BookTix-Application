ALTER TABLE public.session
    ADD COLUMN expires_at timestamp with time zone;

UPDATE public.session
SET expires_at = COALESCE(last_activity_at, login_at) + INTERVAL '30 minutes';

ALTER TABLE public.session
    ALTER COLUMN expires_at SET NOT NULL;

CREATE INDEX idx_session_active_expiry
    ON public.session (account_id, expires_at)
    WHERE revoked_at IS NULL;
