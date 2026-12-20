ALTER TABLE cinema_branch ADD COLUMN portfolio_demo boolean NOT NULL DEFAULT false;
ALTER TABLE screening ADD COLUMN demo_slot text;
CREATE UNIQUE INDEX uq_demo_slot ON screening(screen_id, demo_slot) WHERE demo_slot IS NOT NULL;
