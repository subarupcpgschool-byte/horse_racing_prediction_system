-- Indexed per-start snapshot for point-in-time detail scores.
-- Formal names may be registered separately from source data; values must be verified.
CREATE TABLE IF NOT EXISTS racing_app.race_names (
 race_date date NOT NULL,
 racecourse text NOT NULL,
 race_number text NOT NULL,
 race_name text NOT NULL CHECK(btrim(race_name)<>''),
 PRIMARY KEY(race_date,racecourse,race_number)
);

-- Only unambiguous formal names from an exact date/course/number match.
CREATE OR REPLACE VIEW racing_app.historical_race_names AS
SELECT race_date,racecourse,race_number_raw AS race_number,min(btrim(race_name)) AS race_name
FROM horse_racing.races
WHERE source_id IN (4,5,6) AND race_number_raw IS NOT NULL
 AND NULLIF(btrim(race_name),'') IS NOT NULL AND btrim(race_name) NOT IN ('名称未登録','未登録')
GROUP BY race_date,racecourse,race_number_raw
HAVING count(DISTINCT btrim(race_name))=1;

CREATE OR REPLACE VIEW racing_app.race_course_origin AS
SELECT racecourse, CASE WHEN bool_and(source_id IN (1,2,3)) THEN true
 WHEN bool_and(source_id IN (4,5,6)) THEN false ELSE NULL::boolean END AS overseas
FROM horse_racing.races WHERE racecourse IS NOT NULL GROUP BY racecourse;

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.race_start_history_v6 AS
WITH live_horse_keys AS (
 SELECT h.*, CASE WHEN legacy_horse_id IS NOT NULL THEN 'H:'||legacy_horse_id::text
                   ELSE 'F:'||jsonb_build_array(provider,horse_key)::text END AS identity_key
 FROM racing_app.horses h
),
-- Prefer explicit live region, then exact historical race, then unambiguous historical course.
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
        rr.race_time_raw AS race_time,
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
        rr.race_time,
        NULLIF(btrim(e.jockey),''),
        CASE WHEN r.provider='nar' AND r.surface='ばんえい' THEN 'BANEI' WHEN r.provider='nar' THEN 'NAR'
             WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS TRUE THEN 'OVERSEAS'
             WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS FALSE THEN 'DOMESTIC' ELSE 'UNKNOWN' END,
        upper(btrim(COALESCE(rr.finish_raw,''))),
        CASE WHEN r.provider='nar' THEN COALESCE(r.nar_field_complete,false) ELSE true END,true,e.status IN ('SCRATCHED','CANCELLED')
 FROM racing_app.races r JOIN racing_app.entries e USING(provider,race_key)
 JOIN live_horse_keys h ON h.provider=e.provider AND h.horse_key=e.horse_key
 LEFT JOIN racing_app.results rr ON rr.provider=e.provider AND rr.race_key=e.race_key AND rr.horse_key=e.horse_key
 LEFT JOIN legacy_race_origin o ON o.race_date=r.race_date AND o.racecourse=r.racecourse AND o.race_number_raw=r.race_number::text
 LEFT JOIN racing_app.race_course_origin c ON c.racecourse=r.racecourse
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
legacy_timing AS (
 SELECT s.identity_key,s.race_date,s.racecourse,s.race_number,s.distance_m,min(btrim(s.race_time)) AS race_time
 FROM scored s JOIN live_confirmed l USING(identity_key,race_date,racecourse,race_number)
 WHERE NOT s.is_live AND s.outcome='RANK' AND s.distance_m>0 AND NULLIF(btrim(s.race_time),'') IS NOT NULL
 GROUP BY s.identity_key,s.race_date,s.racecourse,s.race_number,s.distance_m
 HAVING count(DISTINCT btrim(s.race_time))=1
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
)
SELECT k.identity_key,k.unique_race,k.race_date,k.racecourse,k.race_number,k.region,k.jockey,k.finish,
       k.finish_rank,k.outcome,k.race_score,k.distance_m,k.distance_points,
       COALESCE(NULLIF(btrim(k.race_time),''), t.race_time) AS race_time
FROM kept k LEFT JOIN legacy_timing t ON k.is_live AND k.outcome='RANK'
  AND k.identity_key=t.identity_key AND k.race_date=t.race_date AND k.racecourse=t.racecourse
  AND k.race_number=t.race_number AND k.distance_m=t.distance_m
WITH DATA;
CREATE UNIQUE INDEX IF NOT EXISTS race_start_history_v6_unique_idx ON racing_app.race_start_history_v6(unique_race,identity_key);
CREATE INDEX IF NOT EXISTS race_start_history_v6_horse_idx ON racing_app.race_start_history_v6(identity_key,race_date);
CREATE INDEX IF NOT EXISTS race_start_history_v6_jockey_idx ON racing_app.race_start_history_v6(region,jockey,race_date);
