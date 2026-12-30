-- Additive migration. First initialization populates the snapshot; historical source tables are untouched.
ALTER TABLE racing_app.horses ADD COLUMN IF NOT EXISTS retired boolean;

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.horse_list_stats AS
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
         rr.jockey,rr.body_weight_raw AS raw_weight,
         upper(btrim(COALESCE(rr.finish_raw,''))) AS finish,
         r.source_id IN (1,4,5) AS field_eligible,
         false AS is_live, false AS entry_cancelled
  FROM horse_racing.race_results rr JOIN horse_racing.races r USING(race_id)
  UNION ALL
  SELECT h.identity_key,
         'F:'||jsonb_build_array(r.provider,r.race_key)::text,
         r.race_date,r.racecourse,r.race_number::text,
         e.jockey,rr.body_weight::text,
         upper(btrim(COALESCE(rr.finish_raw,''))),
         true,true,e.status IN ('SCRATCHED','CANCELLED')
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
    CASE WHEN outcome='DQ' THEN -1::bigint
         WHEN outcome='RANK' AND field_eligible AND ambiguous_rows=0 AND finish_rank<=starters THEN starters-finish_rank
         ELSE NULL::bigint END AS race_score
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
aggregate_stats AS (
 SELECT identity_key,
   count(*) FILTER (WHERE outcome IN ('RANK','DQ','NONFINISH')) AS starts,
   count(*) FILTER (WHERE outcome='RANK' AND finish_rank=1) AS wins,
   count(race_score) AS scored_runs,
   sum(race_score) AS total_score,
   avg(race_score) AS expectation,
   string_agg(DISTINCT NULLIF(btrim(jockey),''),' / ' ORDER BY NULLIF(btrim(jockey),'')) FILTER (WHERE outcome IN ('RANK','DQ','NONFINISH')) AS jockeys,
   (array_agg(body_weight ORDER BY race_date DESC, is_live DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight,
   (array_agg(race_date ORDER BY race_date DESC, is_live DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight_date
 FROM kept GROUP BY identity_key
)
SELECT m.identity_key,m.name,m.birth_year,m.retired,
       COALESCE(s.starts,0::bigint) AS starts,COALESCE(s.wins,0::bigint) AS wins,
       100.0*s.wins/NULLIF(s.starts,0) AS win_rate,
       COALESCE(s.scored_runs,0::bigint) AS scored_runs,s.total_score,s.expectation,
       s.jockeys,s.body_weight,s.body_weight_date
FROM master m LEFT JOIN aggregate_stats s USING(identity_key)
WITH DATA;

-- Concurrent refresh retains access for readers. Unique identity is mandatory.
CREATE UNIQUE INDEX IF NOT EXISTS horse_list_stats_identity_idx ON racing_app.horse_list_stats(identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_win_rate_idx ON racing_app.horse_list_stats(win_rate DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_wins_idx ON racing_app.horse_list_stats(wins DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_expectation_idx ON racing_app.horse_list_stats(expectation DESC NULLS LAST,identity_key);
