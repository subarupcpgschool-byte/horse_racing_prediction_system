-- Additive upgrade: do not rewrite the historical schema or the existing horse statistics view.
ALTER TABLE racing_app.horses ADD COLUMN IF NOT EXISTS overseas boolean;
ALTER TABLE racing_app.races ADD COLUMN IF NOT EXISTS overseas boolean;

-- Source-origin classification. An explicitly supplied origin takes precedence.
-- Source origin is a proxy for racing jurisdiction, not a claim about birth country.
CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.horse_origin_stats AS
WITH live_keys AS (
 SELECT h.*, CASE WHEN legacy_horse_id IS NOT NULL THEN 'H:'||legacy_horse_id::text
                   ELSE 'F:'||jsonb_build_array(provider,horse_key)::text END AS identity_key
 FROM racing_app.horses h
),
latest_known AS (
 SELECT DISTINCT ON (identity_key) identity_key,legacy_horse_id,overseas
 FROM live_keys
 ORDER BY identity_key,(overseas IS NOT NULL) DESC,updated_at DESC,provider,horse_key
)
SELECT 'H:'||h.horse_id::text AS identity_key,
       COALESCE(l.overseas, CASE WHEN h.source_id IN (1,2,3) THEN true WHEN h.source_id IN (4,5,6) THEN false ELSE NULL::boolean END) AS overseas
FROM horse_racing.horses h LEFT JOIN latest_known l ON l.legacy_horse_id=h.horse_id
UNION ALL
SELECT identity_key,overseas FROM latest_known WHERE legacy_horse_id IS NULL
WITH DATA;
CREATE UNIQUE INDEX IF NOT EXISTS horse_origin_stats_identity_idx ON racing_app.horse_origin_stats(identity_key);

-- Birth date, body weight and official career records are not present in the historical data.
-- Store verified metadata as optional fields. Region is an observed racing-data grouping.
CREATE TABLE IF NOT EXISTS racing_app.jockey_profiles (
 region text NOT NULL CHECK(region IN ('DOMESTIC','OVERSEAS','UNKNOWN')),
 jockey_name text NOT NULL,
 birth_date date,
 body_weight_kg numeric CHECK(body_weight_kg>0),
 debut_date date,
 retired boolean,
 retired_on date,
 overseas boolean,
 PRIMARY KEY(region,jockey_name),
 CHECK(retired_on IS NULL OR debut_date IS NULL OR retired_on>=debut_date)
);

-- Version 5 uses weighted raw points and -20 for disqualifications. A new view ensures existing installations
-- do not silently retain the old calculation under CREATE IF NOT EXISTS.
CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.jockey_list_stats_v6 AS
WITH live_horse_keys AS (
 SELECT h.*, CASE WHEN legacy_horse_id IS NOT NULL THEN 'H:'||legacy_horse_id::text
                   ELSE 'F:'||jsonb_build_array(provider,horse_key)::text END AS identity_key
 FROM racing_app.horses h
),
-- Only infer live race region for an exact matching historical race; otherwise leave it unknown.
legacy_race_origin AS (
 SELECT race_date,racecourse,race_number_raw,
   CASE WHEN bool_and(source_id IN (1,2,3)) THEN true
        WHEN bool_and(source_id IN (4,5,6)) THEN false ELSE NULL::boolean END AS overseas
 FROM horse_racing.races
 WHERE race_number_raw IS NOT NULL
 GROUP BY race_date,racecourse,race_number_raw
),
raw_results AS (
 SELECT 'H:'||rr.horse_id::text AS identity_key,
        'H:'||r.race_id::text AS unique_race,
        r.race_date,r.racecourse,r.race_number_raw AS race_number,
         racing_app.score_distance_m(r.distance_raw) AS distance_m,
        NULLIF(btrim(rr.jockey),'') AS jockey,
        CASE WHEN r.source_id IN (1,2,3) THEN 'OVERSEAS'
             WHEN r.source_id IN (4,5,6) THEN 'DOMESTIC' ELSE 'UNKNOWN' END AS region,
        upper(btrim(COALESCE(rr.finish_raw,''))) AS finish,
        r.source_id IN (1,4,5) AS field_eligible,
        false AS is_live,false AS entry_cancelled
 FROM horse_racing.race_results rr JOIN horse_racing.races r USING(race_id)
 UNION ALL
 SELECT h.identity_key,
        'F:'||jsonb_build_array(r.provider,r.race_key)::text,
        r.race_date,r.racecourse,r.race_number::text,
         CASE WHEN r.distance_m>0 THEN r.distance_m END,
        NULLIF(btrim(e.jockey),''),
        CASE WHEN r.provider='nar' AND r.surface='ばんえい' THEN 'BANEI' WHEN r.provider='nar' THEN 'NAR'
             WHEN COALESCE(r.overseas,o.overseas) IS TRUE THEN 'OVERSEAS'
             WHEN COALESCE(r.overseas,o.overseas) IS FALSE THEN 'DOMESTIC' ELSE 'UNKNOWN' END,
        upper(btrim(COALESCE(rr.finish_raw,''))),
        CASE WHEN r.provider='nar' THEN COALESCE(r.nar_field_complete,false) ELSE true END,true,e.status IN ('SCRATCHED','CANCELLED')
 FROM racing_app.races r JOIN racing_app.entries e USING(provider,race_key)
 JOIN live_horse_keys h ON h.provider=e.provider AND h.horse_key=e.horse_key
 LEFT JOIN racing_app.results rr ON rr.provider=e.provider AND rr.race_key=e.race_key AND rr.horse_key=e.horse_key
 LEFT JOIN legacy_race_origin o ON o.race_date=r.race_date AND o.racecourse=r.racecourse AND o.race_number_raw=r.race_number::text
 WHERE r.status='FINAL'
),
classified AS (
 SELECT raw_results.*,
  CASE WHEN finish ~ '^[0-9]{1,3}$' THEN NULLIF(finish::integer,0) END AS finish_rank,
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
live_confirmed AS (
 SELECT DISTINCT identity_key,race_date,racecourse,race_number
 FROM scored WHERE is_live AND outcome IN ('RANK','DQ','NONFINISH') AND identity_key LIKE 'H:%'
),
live_kept AS (
 SELECT DISTINCT ON (identity_key,race_date,racecourse,race_number) *
 FROM scored WHERE is_live AND outcome IN ('RANK','DQ','NONFINISH')
 ORDER BY identity_key,race_date,racecourse,race_number,(race_score IS NOT NULL) DESC,unique_race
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
 SELECT region,jockey,distance_m,sum(distance_points) AS points
 FROM kept WHERE jockey IS NOT NULL AND distance_m>0 AND distance_points IS NOT NULL GROUP BY region,jockey,distance_m
),
distance_ranked AS (
 SELECT *,dense_rank() OVER (PARTITION BY region,jockey ORDER BY points DESC) AS distance_rank
 FROM distance_totals
),
distance_labels AS (
 SELECT region,jockey,string_agg(distance_rank||'位: '||distance_m||'m ('||points||'点)', ' / ' ORDER BY distance_rank,distance_m) AS preferred_distances
 FROM distance_ranked WHERE distance_rank<=3 GROUP BY region,jockey
)
SELECT region,jockey AS name,
       count(*) AS starts,
       count(*) FILTER (WHERE outcome='RANK' AND finish_rank=1) AS wins,
       count(*) FILTER (WHERE outcome='DQ') AS disqualifications,
       100.0*(count(*) FILTER (WHERE outcome='RANK' AND finish_rank=1))/NULLIF(count(*),0) AS win_rate,
       count(race_score) AS scored_runs,
       sum(race_score) AS total_score,
       sum(race_score) AS expectation,
       min(race_date) AS first_race_date,max(race_date) AS last_race_date,d.preferred_distances
FROM kept LEFT JOIN distance_labels d USING(region,jockey) WHERE jockey IS NOT NULL
GROUP BY region,jockey,d.preferred_distances
WITH DATA;
CREATE UNIQUE INDEX IF NOT EXISTS jockey_list_stats_v6_identity_idx ON racing_app.jockey_list_stats_v6(region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v6_win_rate_idx ON racing_app.jockey_list_stats_v6(win_rate DESC NULLS LAST,region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v6_wins_idx ON racing_app.jockey_list_stats_v6(wins DESC NULLS LAST,region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v6_expectation_idx ON racing_app.jockey_list_stats_v6(expectation DESC NULLS LAST,region,name);
