-- Local calendar slots are stable across restarts. Never re-open a cancelled show.
INSERT INTO branch_movie(branch_id,movie_id,description)
SELECT b.branch_id,m.movie_id,m.description FROM cinema_branch b CROSS JOIN movie m
WHERE b.portfolio_demo AND b.status='ACTIVE' AND m.status='ACTIVE'
  AND m.release_date <= (now() AT TIME ZONE 'Asia/Karachi')::date
ON CONFLICT DO NOTHING;

WITH eligible AS (
  SELECT b.branch_id,r.screen_id,m.movie_id,m.duration_min,
    row_number() OVER(PARTITION BY r.screen_id ORDER BY m.title)-1 AS position,
    count(*) OVER(PARTITION BY r.screen_id) AS total,
    CASE b.name WHEN 'BookTix Lahore' THEN 15 WHEN 'BookTix Islamabad' THEN 30 ELSE 0 END AS shift
  FROM cinema_branch b JOIN screen r USING(branch_id)
  JOIN branch_movie bm USING(branch_id) JOIN movie m USING(movie_id)
  WHERE b.portfolio_demo AND b.status='ACTIVE' AND r.status='ACTIVE' AND bm.enabled AND r.name='Screen 1'
    AND m.status='ACTIVE' AND m.release_date <= (now() AT TIME ZONE 'Asia/Karachi')::date
    AND m.duration_min<=240
), slots AS (
 SELECT e.*, ((day+time '10:00'+make_interval(hours=>slot*4,mins=>shift)) AT TIME ZONE 'Asia/Karachi') AS start_time,
    to_char(day,'YYYY-MM-DD')||'/'||slot AS stamp
 FROM eligible e CROSS JOIN generate_series(0,13) n CROSS JOIN generate_series(0,3) slot
 CROSS JOIN LATERAL (SELECT (now() AT TIME ZONE 'Asia/Karachi')::date + n AS day) d
 WHERE mod((day-date '2000-01-01')*4+slot+shift, total)=position
), added AS (
 INSERT INTO screening(movie_id,screen_id,starts_at,ends_at,price,premium_price,vip_price,demo_slot)
 SELECT movie_id,screen_id,start_time,start_time+make_interval(mins=>duration_min),800,1200,1600,stamp FROM slots a
 WHERE start_time>now() AND NOT EXISTS (SELECT FROM screening s WHERE s.screen_id=a.screen_id
   AND s.status IN ('ACTIVE','SCHEDULED') AND s.starts_at<a.start_time+make_interval(mins=>a.duration_min)
   AND s.ends_at>a.start_time)
 ON CONFLICT(screen_id,demo_slot) WHERE demo_slot IS NOT NULL DO NOTHING
 RETURNING screening_id,screen_id
)
INSERT INTO screening_seat(screening_id,screen_id,seat_id,state)
SELECT a.screening_id,a.screen_id,s.seat_id,CASE WHEN s.status='ACTIVE' THEN 'AVAILABLE' ELSE 'BLOCKED' END
FROM added a JOIN seat s USING(screen_id);
