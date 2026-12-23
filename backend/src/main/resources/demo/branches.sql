DO $$
DECLARE town text; cid bigint; bid bigint; room bigint;
BEGIN
  FOREACH town IN ARRAY ARRAY['Karachi','Lahore','Islamabad'] LOOP
    INSERT INTO city(name) SELECT town WHERE NOT EXISTS (SELECT FROM city WHERE lower(name)=lower(town));
    SELECT city_id INTO STRICT cid FROM city WHERE lower(name)=lower(town) AND status='ACTIVE';
    IF EXISTS (SELECT FROM cinema_branch WHERE city_id=cid AND NOT portfolio_demo) THEN
      RAISE EXCEPTION 'Refusing to seed over a non-demo branch in %',town;
    END IF;
    IF EXISTS (SELECT FROM cinema_branch WHERE city_id=cid AND portfolio_demo) THEN CONTINUE; END IF;
    INSERT INTO cinema_branch(name,address,city_id,portfolio_demo)
      VALUES ('BookTix '||town,'Portfolio demo only',cid,true) RETURNING branch_id INTO bid;
    INSERT INTO screen(branch_id,name) VALUES(bid,'Screen 1') RETURNING screen_id INTO room;
    INSERT INTO seat(screen_id,label,seat_type)
      SELECT room,chr(64+r)||lpad(n::text,2,'0'),
        CASE WHEN r=7 THEN 'VIP' WHEN r>=5 THEN 'PREMIUM' ELSE 'STANDARD' END
      FROM generate_series(1,7) r CROSS JOIN generate_series(1,16) n;
    INSERT INTO policy(branch_id,policy_type,version,cutoff_minutes,decision,effective_at)
      VALUES(bid,'CANCELLATION',1,120,'APPROVED',now()),(bid,'TRANSFER',1,30,'APPROVED',now());
    INSERT INTO audit_event(action,target_type,target_id,outcome) VALUES('DEMO_BRANCH','BRANCH',bid::text,'SUCCESS');
  END LOOP;
END $$;
