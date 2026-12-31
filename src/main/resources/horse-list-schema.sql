-- Additive migration. First initialization populates the snapshot; historical source tables are untouched.
ALTER TABLE racing_app.horses ADD COLUMN IF NOT EXISTS retired boolean;
ALTER TABLE racing_app.races ADD COLUMN IF NOT EXISTS nar_field_complete boolean;

-- Shared rules for all three scoring snapshots. Functions use quoted SQL bodies
-- so Spring SQL initialization can apply them without dollar-quote splitting.
CREATE OR REPLACE FUNCTION racing_app.distance_rank_points(bigint,integer,text,boolean,bigint)
RETURNS bigint LANGUAGE SQL IMMUTABLE AS 'SELECT CASE
 WHEN $3 = ''RANK'' AND $4 AND $5=0 AND $2 BETWEEN 1 AND $1 THEN $1-$2
 ELSE NULL::bigint END';

CREATE OR REPLACE FUNCTION racing_app.distance_weighted_race_score(bigint,integer,text,boolean,bigint)
RETURNS bigint LANGUAGE SQL IMMUTABLE AS 'SELECT CASE
 WHEN $3 = ''DQ'' THEN -20::bigint
 ELSE racing_app.distance_rank_points($1,$2,$3,$4,$5)*CASE $2 WHEN 1 THEN 8 WHEN 2 THEN 5 WHEN 3 THEN 3 ELSE 1 END END';

-- Only recorded metre distances; unknown/foreign units are not guessed.
CREATE OR REPLACE FUNCTION racing_app.score_distance_m(text)
RETURNS integer LANGUAGE SQL IMMUTABLE RETURNS NULL ON NULL INPUT AS 'SELECT CASE
 WHEN regexp_replace(btrim($1), ''[mMｍＭ[:space:]]'', '''', ''g'') ~ ''^[0-9]{1,5}$''
 THEN NULLIF(regexp_replace(btrim($1), ''[mMｍＭ[:space:]]'', '''', ''g'')::integer,0)
 ELSE NULL::integer END';

CREATE OR REPLACE FUNCTION racing_app.horse_age_points_distance(integer)
RETURNS integer LANGUAGE SQL IMMUTABLE RETURNS NULL ON NULL INPUT AS 'SELECT CASE
 WHEN $1<0 THEN NULL::integer
 WHEN $1=0 THEN 10 WHEN $1=1 THEN 15 WHEN $1=2 THEN 18
 WHEN $1=3 THEN 25 ELSE 20-2*($1-4) END';

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.horse_list_stats_v5 AS
WITH
live_horse_keys AS (
  SELECT h.*, CASE WHEN legacy_horse_id IS NOT NULL THEN 'H:' || legacy_horse_id::text
                   ELSE 'F:' || jsonb_build_array(provider,horse_key)::text END AS identity_key
  FROM racing_app.horses h
),
latest_live_horses AS (
  SELECT DISTINCT ON (identity_key) * FROM live_horse_keys
  ORDER BY identity_key, updated_at DESC, provider, horse_key
),
master AS (
  SELECT 'H:'||h.horse_id::text AS identity_key,
         COALESCE(l.name,h.horse_name) AS name,
         COALESCE(l.birth_year,h.estimated_birth_year::integer) AS birth_year,
         CASE WHEN l.retired IS NOT NULL THEN l.retired
              WHEN h.deregistration_date IS NOT NULL AND h.deregistration_date <= (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')::date THEN true
              ELSE NULL::boolean END AS retired
  FROM horse_racing.horses h LEFT JOIN latest_live_horses l ON l.legacy_horse_id=h.horse_id
  UNION ALL
  SELECT identity_key,name,birth_year,retired FROM latest_live_horses WHERE legacy_horse_id IS NULL
),
-- Explicitly exclude cancelled entries. Include known nonfinishers in starters,
-- but do not invent a score for statuses other than rank and disqualification.
raw_results AS (
  SELECT 'H:'||rr.horse_id::text AS identity_key,
         'H:'||r.race_id::text AS unique_race,
         r.race_date,r.racecourse,r.race_number_raw AS race_number,
         racing_app.score_distance_m(r.distance_raw) AS distance_m,
         rr.jockey,rr.body_weight_raw AS raw_weight,
         upper(btrim(COALESCE(rr.finish_raw,''))) AS finish,
         r.source_id IN (1,4,5) AS field_eligible,
         false AS is_live, false AS entry_cancelled
  FROM horse_racing.race_results rr JOIN horse_racing.races r USING(race_id)
  UNION ALL
  SELECT h.identity_key,
         'F:'||jsonb_build_array(r.provider,r.race_key)::text,
         r.race_date,r.racecourse,r.race_number::text,
         CASE WHEN r.distance_m>0 THEN r.distance_m END,
         e.jockey,rr.body_weight::text,
         upper(btrim(COALESCE(rr.finish_raw,''))),
         CASE WHEN r.provider='nar' THEN COALESCE(r.nar_field_complete,false) ELSE true END,true,e.status IN ('SCRATCHED','CANCELLED')
  FROM racing_app.races r JOIN racing_app.entries e USING(provider,race_key)
  JOIN live_horse_keys h ON h.provider=e.provider AND h.horse_key=e.horse_key
  LEFT JOIN racing_app.results rr ON rr.provider=e.provider AND rr.race_key=e.race_key AND rr.horse_key=e.horse_key
  WHERE r.status='FINAL'
),
classified AS (
  SELECT raw_results.*,
    CASE WHEN finish ~ '^[0-9]{1,3}$' THEN NULLIF(finish::integer,0) END AS finish_rank,
    CASE WHEN raw_weight ~ '^[0-9]{1,4}(\.[0-9]{1,2})?$' THEN NULLIF(raw_weight::numeric,0) END AS body_weight,
    CASE
      WHEN entry_cancelled OR finish IN ('取','除','取消','除外','出走取消','競走除外','NR','SCR','SCRATCHED','WITHDRAWN','NON RUNNER','NON-RUNNER','CANCELLED') THEN 'SCRATCH'
      WHEN finish IN ('失','失格','DSQ','DQ','DISQUALIFIED') THEN 'DQ'
      WHEN finish ~ '^[0-9]{1,3}$' THEN CASE WHEN finish::integer>0 THEN 'RANK' ELSE 'UNKNOWN' END
      WHEN finish IN ('中','中止','競走中止','PU','F','UR','BD','RR','RO','SU','REF','CO','LFT','DNF','PULLED UP','FELL','UNSEATED') THEN 'NONFINISH'
      ELSE 'UNKNOWN'
    END AS outcome
  FROM raw_results
),
field_counts AS (
  SELECT classified.*,
    count(*) FILTER (WHERE outcome IN ('RANK','DQ','NONFINISH')) OVER (PARTITION BY unique_race) AS starters,
    count(*) FILTER (WHERE outcome='UNKNOWN') OVER (PARTITION BY unique_race) AS ambiguous_rows
  FROM classified
),
scored AS (
  SELECT field_counts.*,
    racing_app.distance_weighted_race_score(starters,finish_rank,outcome,field_eligible,ambiguous_rows) AS race_score,
    racing_app.distance_rank_points(starters,finish_rank,outcome,field_eligible,ambiguous_rows) AS distance_points
  FROM field_counts
),
-- Only a verified identity link and exact race date/course/number can supersede
-- a historical result. No fuzzy merge by horse name.
live_confirmed AS (
  SELECT DISTINCT identity_key,race_date,racecourse,race_number
  FROM scored WHERE is_live AND outcome IN ('RANK','DQ','NONFINISH') AND identity_key LIKE 'H:%'
),
live_kept AS (
  SELECT DISTINCT ON (identity_key,race_date,racecourse,race_number) *
  FROM scored WHERE is_live AND outcome IN ('RANK','DQ','NONFINISH')
  ORDER BY identity_key,race_date,racecourse,race_number, (race_score IS NOT NULL) DESC, unique_race
),
kept AS (
  SELECT s.* FROM scored s
  WHERE NOT s.is_live AND s.outcome IN ('RANK','DQ','NONFINISH') AND NOT EXISTS (
    SELECT 1 FROM live_confirmed l WHERE l.identity_key=s.identity_key AND l.race_date=s.race_date
      AND l.racecourse=s.racecourse AND l.race_number=s.race_number
  )
  UNION ALL SELECT * FROM live_kept
),
distance_totals AS (
 SELECT identity_key,distance_m,sum(distance_points) AS points
 FROM kept WHERE distance_m>0 AND distance_points IS NOT NULL GROUP BY identity_key,distance_m
),
distance_ranked AS (
 SELECT *,dense_rank() OVER (PARTITION BY identity_key ORDER BY points DESC) AS distance_rank
 FROM distance_totals
),
distance_labels AS (
 SELECT identity_key,string_agg(distance_rank||'位: '||distance_m||'m ('||points||'点)', ' / ' ORDER BY distance_rank,distance_m) AS preferred_distances
 FROM distance_ranked WHERE distance_rank<=3 GROUP BY identity_key
),
aggregate_stats AS (
 SELECT identity_key,
   count(*) FILTER (WHERE outcome IN ('RANK','DQ','NONFINISH')) AS starts,
   count(*) FILTER (WHERE outcome='RANK' AND finish_rank=1) AS wins,
   count(race_score) AS scored_runs,
   sum(race_score) AS total_score,
   avg(race_score) AS race_average,
   string_agg(DISTINCT NULLIF(btrim(jockey),''),' / ' ORDER BY NULLIF(btrim(jockey),'')) FILTER (WHERE outcome IN ('RANK','DQ','NONFINISH')) AS jockeys,
   (array_agg(body_weight ORDER BY race_date DESC, is_live DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight,
   (array_agg(race_date ORDER BY race_date DESC, is_live DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight_date
 FROM kept GROUP BY identity_key
),
aged_master AS (
 SELECT m.*,CASE WHEN birth_year BETWEEN 1800 AND extract(year FROM CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')::integer
   THEN racing_app.horse_age_points_distance(extract(year FROM CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')::integer-birth_year) END AS age_points
 FROM master m
)
SELECT m.identity_key,m.name,m.birth_year,m.retired,
       COALESCE(s.starts,0::bigint) AS starts,COALESCE(s.wins,0::bigint) AS wins,
       100.0*s.wins/NULLIF(s.starts,0) AS win_rate,
       COALESCE(s.scored_runs,0::bigint) AS scored_runs,s.total_score,s.race_average,m.age_points,
       CASE WHEN s.race_average IS NULL AND m.age_points IS NULL THEN NULL::numeric
            ELSE COALESCE(s.race_average,0)+COALESCE(m.age_points,0) END AS expectation,
       s.jockeys,s.body_weight,s.body_weight_date,d.preferred_distances
FROM aged_master m LEFT JOIN aggregate_stats s USING(identity_key) LEFT JOIN distance_labels d USING(identity_key)
WITH DATA;

-- Concurrent refresh retains access for readers. Unique identity is mandatory.
CREATE UNIQUE INDEX IF NOT EXISTS horse_list_stats_v5_identity_idx ON racing_app.horse_list_stats_v5(identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v5_win_rate_idx ON racing_app.horse_list_stats_v5(win_rate DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v5_wins_idx ON racing_app.horse_list_stats_v5(wins DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v5_expectation_idx ON racing_app.horse_list_stats_v5(expectation DESC NULLS LAST,identity_key);
