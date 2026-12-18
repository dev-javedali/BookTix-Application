ALTER TABLE screening ADD COLUMN premium_price numeric(12,2), ADD COLUMN vip_price numeric(12,2);
ALTER TABLE branch_movie ADD COLUMN enabled boolean NOT NULL DEFAULT true;
CREATE FUNCTION seat_price(s screening, a seat) RETURNS numeric LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(CASE upper(a.seat_type) WHEN 'VIP' THEN s.vip_price WHEN 'PREMIUM' THEN s.premium_price END,s.price)
$$;
