-- Reversible identity aliases. Existing source IDs/results remain intact.
CREATE TABLE IF NOT EXISTS racing_app.horse_identity_map (
 raw_identity_key text PRIMARY KEY, identity_key text NOT NULL
);
CREATE INDEX IF NOT EXISTS horse_identity_map_canonical_idx ON racing_app.horse_identity_map(identity_key);
CREATE INDEX IF NOT EXISTS app_entry_horse_idx ON racing_app.entries(provider,horse_key);

CREATE OR REPLACE FUNCTION racing_app.horse_sex_label(text)
RETURNS text LANGUAGE SQL IMMUTABLE AS 'SELECT CASE
 WHEN lower(btrim($1)) IN (''牡'',''牡馬'',''オス'',''雄'',''m'',''male'',''c'',''colt'',''h'',''horse'',''stallion'',''1'') THEN ''牡''
 WHEN lower(btrim($1)) IN (''牝'',''牝馬'',''メス'',''雌'',''f'',''female'',''filly'',''mare'',''2'') THEN ''牝''
 WHEN lower(btrim($1)) IN (''せん'',''セン'',''騸'',''騸馬'',''せん馬'',''セン馬'',''g'',''gelding'',''3'') THEN ''セン'' END';

CREATE OR REPLACE VIEW racing_app.horse_identity_profiles AS
WITH live_keys AS (
 SELECT h.*,CASE WHEN h.legacy_horse_id IS NOT NULL THEN 'H:'||h.legacy_horse_id::text
     ELSE 'F:'||jsonb_build_array(h.provider,h.horse_key)::text END AS raw_identity_key
 FROM racing_app.horses h
), live_dates AS (
 SELECT h.raw_identity_key,min(r.race_date) AS first_date,max(r.race_date) AS last_date
 FROM live_keys h JOIN racing_app.entries e USING(provider,horse_key)
 JOIN racing_app.races r USING(provider,race_key)
 WHERE e.status='ENTERED' AND r.status='FINAL'
 GROUP BY h.raw_identity_key
), live_master AS (
 SELECT raw_identity_key,
    (array_agg(name ORDER BY updated_at DESC,provider,horse_key))[1] AS name,
    (array_agg(birth_year ORDER BY updated_at DESC,provider,horse_key) FILTER(WHERE birth_year BETWEEN 1800 AND EXTRACT(year FROM CURRENT_DATE)::int))[1] AS birth_year,
    CASE WHEN bool_or(racing_app.horse_sex_label(sex)='セン') THEN 'セン'
      ELSE (array_agg(racing_app.horse_sex_label(sex) ORDER BY updated_at DESC) FILTER(WHERE racing_app.horse_sex_label(sex) IS NOT NULL))[1] END AS sex,
    (array_agg(retired ORDER BY updated_at DESC) FILTER(WHERE retired IS NOT NULL))[1] AS retired,
    (array_agg(COALESCE(overseas,CASE WHEN provider='nar' OR horse_key LIKE 'JRA:%' THEN false END) ORDER BY updated_at DESC)
       FILTER(WHERE overseas IS NOT NULL OR provider='nar' OR horse_key LIKE 'JRA:%'))[1] AS overseas,
    CASE WHEN count(DISTINCT horse_key) FILTER(WHERE horse_key LIKE 'JRA:%')=1 THEN min(horse_key) FILTER(WHERE horse_key LIKE 'JRA:%')
         WHEN count(DISTINCT horse_key) FILTER(WHERE horse_key LIKE 'JRA:%')>1 THEN raw_identity_key END AS jra_id,
    CASE WHEN count(DISTINCT horse_key) FILTER(WHERE provider='nar' AND birth_year IS NOT NULL)=1 THEN min(horse_key) FILTER(WHERE provider='nar' AND birth_year IS NOT NULL)
         WHEN count(DISTINCT horse_key) FILTER(WHERE provider='nar' AND birth_year IS NOT NULL)>1 THEN raw_identity_key END AS nar_id,
    bool_or(provider='nar') AS has_nar
 FROM live_keys GROUP BY raw_identity_key
)
SELECT 'H:'||h.horse_id::text AS raw_identity_key,COALESCE(l.name,h.horse_name) AS name,
 COALESCE(l.birth_year,h.estimated_birth_year::integer) AS birth_year,
 CASE WHEN l.sex='セン' OR racing_app.horse_sex_label(h.sex)='セン' THEN 'セン' ELSE COALESCE(l.sex,CASE WHEN h.source_id IN (1,2,3) AND upper(btrim(h.sex))='M' THEN '牝' ELSE racing_app.horse_sex_label(h.sex) END) END AS sex,
 COALESCE(l.retired,CASE WHEN h.deregistration_date<=CURRENT_DATE THEN true END) AS retired,
 COALESCE(l.overseas,CASE WHEN h.source_id IN (1,2,3) THEN true WHEN h.source_id IN (4,5,6) THEN false END) AS overseas,
 least(h.first_observed_race,d.first_date) AS first_date,greatest(h.last_observed_race,d.last_date) AS last_date,
 l.jra_id,l.nar_id,COALESCE(l.has_nar,false) AS has_nar
FROM horse_racing.horses h LEFT JOIN live_master l ON l.raw_identity_key='H:'||h.horse_id::text
LEFT JOIN live_dates d ON d.raw_identity_key='H:'||h.horse_id::text
UNION ALL
SELECT l.raw_identity_key,l.name,l.birth_year,l.sex,l.retired,l.overseas,d.first_date,d.last_date,l.jra_id,l.nar_id,l.has_nar
FROM live_master l LEFT JOIN live_dates d USING(raw_identity_key) WHERE l.raw_identity_key LIKE 'F:%';

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.race_start_history_v7 AS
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
        rr.race_time_raw AS race_time, r.race_name, r.race_type AS surface, rr.horse_number_raw AS horse_number,
        rr.body_weight_raw AS raw_weight, rr.odds_raw AS odds,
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
        rr.race_time, r.race_name,r.surface,e.horse_number::text,rr.body_weight::text,COALESCE(rr.final_odds,nwo.win_odds)::text,
        NULLIF(btrim(e.jockey),''),
        CASE WHEN r.provider='nar' AND r.surface='ばんえい' THEN 'BANEI' WHEN r.provider='nar' THEN 'NAR'
             WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS TRUE THEN 'OVERSEAS'
             WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS FALSE THEN 'DOMESTIC' ELSE 'UNKNOWN' END,
        upper(btrim(COALESCE(rr.finish_raw,''))),
        CASE WHEN r.provider='nar' THEN COALESCE(r.nar_field_complete,false) ELSE true END,true,e.status IN ('SCRATCHED','CANCELLED')
 FROM racing_app.races r JOIN racing_app.entries e USING(provider,race_key)
 JOIN live_horse_keys h ON h.provider=e.provider AND h.horse_key=e.horse_key
 LEFT JOIN racing_app.results rr ON rr.provider=e.provider AND rr.race_key=e.race_key AND rr.horse_key=e.horse_key
 LEFT JOIN racing_app.nar_win_odds nwo ON e.provider='nar' AND nwo.race_key=e.race_key AND nwo.horse_number=e.horse_number
 LEFT JOIN legacy_race_origin o ON o.race_date=r.race_date AND o.racecourse=r.racecourse AND o.race_number_raw=r.race_number::text
 LEFT JOIN racing_app.race_course_origin c ON c.racecourse=r.racecourse
 WHERE r.status='FINAL'
),
mapped AS (
 SELECT COALESCE(m.identity_key,r.identity_key) AS canonical_key,r.*,
   CASE WHEN r.racecourse IS NOT NULL AND r.race_number ~ '^[0-9]{1,3}$'
     THEN jsonb_build_array(r.race_date,btrim(r.racecourse),r.race_number::int)::text ELSE r.unique_race END AS race_match
 FROM raw_results r LEFT JOIN racing_app.horse_identity_map m ON m.raw_identity_key=r.identity_key
),
one_per_source AS (
 SELECT DISTINCT ON (unique_race,canonical_key) * FROM mapped
 ORDER BY unique_race,canonical_key,(NOT entry_cancelled) DESC,(finish<>'') DESC,(race_time IS NOT NULL) DESC,identity_key
),
classified AS (
 SELECT one_per_source.*,
  CASE WHEN raw_weight ~ '^[0-9]{1,4}(\.[0-9]{1,2})?$' THEN NULLIF(raw_weight::numeric,0) END AS body_weight,
  CASE WHEN finish ~ '^[0-9]{1,3}$' THEN NULLIF(finish::integer,0) END AS finish_rank,
  CASE
    WHEN entry_cancelled OR finish IN ('取','除','取消','除外','出走取消','競走除外','NR','SCR','SCRATCHED','WITHDRAWN','NON RUNNER','NON-RUNNER','CANCELLED') THEN 'SCRATCH'
    WHEN finish IN ('失','失格','DSQ','DQ','DISQUALIFIED') THEN 'DQ'
    WHEN finish ~ '^[0-9]{1,3}$' THEN CASE WHEN finish::integer>0 THEN 'RANK' ELSE 'UNKNOWN' END
    WHEN finish IN ('中','中止','競走中止','PU','F','UR','BD','RR','RO','SU','REF','CO','LFT','DNF','PULLED UP','FELL','UNSEATED') THEN 'NONFINISH'
    ELSE 'UNKNOWN'
  END AS outcome
 FROM one_per_source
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
eligible AS (
 SELECT * FROM scored WHERE outcome IN ('RANK','DQ','NONFINISH')
),
kept AS (
 SELECT DISTINCT ON (canonical_key,race_match) * FROM eligible
 ORDER BY canonical_key,race_match,is_live DESC,(race_score IS NOT NULL) DESC,(race_time IS NOT NULL) DESC,unique_race,identity_key
),
timing AS (
 SELECT canonical_key,race_match,distance_m,min(btrim(race_time)) AS race_time
 FROM eligible WHERE outcome='RANK' AND distance_m>0 AND NULLIF(btrim(race_time),'') IS NOT NULL
 GROUP BY canonical_key,race_match,distance_m HAVING count(DISTINCT btrim(race_time))=1
)
SELECT k.canonical_key AS identity_key,k.unique_race,k.race_date,k.racecourse,k.race_number,k.region,k.jockey,k.finish,
 k.finish_rank,k.outcome,k.race_score,k.distance_m,k.distance_points,
 COALESCE(NULLIF(btrim(k.race_time),''),t.race_time) AS race_time,k.race_name,k.surface,k.horse_number,k.body_weight,k.odds
FROM kept k LEFT JOIN timing t ON k.outcome='RANK' AND t.canonical_key=k.canonical_key AND t.race_match=k.race_match AND t.distance_m=k.distance_m
WITH NO DATA;
CREATE UNIQUE INDEX IF NOT EXISTS race_start_history_v7_unique_idx ON racing_app.race_start_history_v7(unique_race,identity_key);
CREATE INDEX IF NOT EXISTS race_start_history_v7_horse_idx ON racing_app.race_start_history_v7(identity_key,race_date);
CREATE INDEX IF NOT EXISTS race_start_history_v7_jockey_idx ON racing_app.race_start_history_v7(region,jockey,race_date);

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.horse_list_stats_v6 AS
WITH profiles AS (
 SELECT COALESCE(m.identity_key,p.raw_identity_key) AS identity_key,p.*
 FROM racing_app.horse_identity_profiles p LEFT JOIN racing_app.horse_identity_map m USING(raw_identity_key)
), master AS (
 SELECT identity_key,
  (array_agg(name ORDER BY last_date DESC NULLS LAST,raw_identity_key))[1] AS name,
  (array_agg(birth_year ORDER BY (jra_id IS NOT NULL OR nar_id IS NOT NULL) DESC,last_date DESC NULLS LAST,raw_identity_key)
      FILTER(WHERE birth_year IS NOT NULL))[1] AS birth_year,
  CASE WHEN bool_or(sex='セン') THEN 'セン' ELSE (array_agg(sex ORDER BY last_date DESC NULLS LAST,raw_identity_key) FILTER(WHERE sex IS NOT NULL))[1] END AS sex,
  (array_agg(retired ORDER BY last_date DESC NULLS LAST,raw_identity_key) FILTER(WHERE retired IS NOT NULL))[1] AS retired,
  CASE WHEN bool_or(overseas=false) THEN false WHEN bool_or(overseas=true) THEN true END AS overseas,
  bool_or(has_nar) AS has_nar,count(*) AS alias_count
 FROM profiles GROUP BY identity_key
),
kept AS (SELECT * FROM racing_app.race_start_history_v7),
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
   (array_agg(body_weight ORDER BY race_date DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight,
   (array_agg(race_date ORDER BY race_date DESC, unique_race DESC) FILTER (WHERE body_weight IS NOT NULL AND outcome IN ('RANK','DQ','NONFINISH')))[1] AS body_weight_date
 FROM kept GROUP BY identity_key
),
aged_master AS (
 SELECT m.*,CASE WHEN birth_year BETWEEN 1800 AND extract(year FROM CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')::integer
   THEN racing_app.horse_age_points_distance(extract(year FROM CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')::integer-birth_year) END AS age_points
 FROM master m
)
SELECT m.identity_key,m.name,m.birth_year,m.retired,m.sex,m.overseas,m.has_nar,m.alias_count,
       COALESCE(s.starts,0::bigint) AS starts,COALESCE(s.wins,0::bigint) AS wins,
       100.0*s.wins/NULLIF(s.starts,0) AS win_rate,
       COALESCE(s.scored_runs,0::bigint) AS scored_runs,s.total_score,s.race_average,m.age_points,
       CASE WHEN s.race_average IS NULL AND m.age_points IS NULL THEN NULL::numeric
            ELSE COALESCE(s.race_average,0)+COALESCE(m.age_points,0) END AS expectation,
       s.jockeys,s.body_weight,s.body_weight_date,d.preferred_distances
FROM aged_master m LEFT JOIN aggregate_stats s USING(identity_key) LEFT JOIN distance_labels d USING(identity_key)
WITH NO DATA;

-- Concurrent refresh retains access for readers. Unique identity is mandatory.
CREATE UNIQUE INDEX IF NOT EXISTS horse_list_stats_v6_identity_idx ON racing_app.horse_list_stats_v6(identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v6_win_rate_idx ON racing_app.horse_list_stats_v6(win_rate DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v6_wins_idx ON racing_app.horse_list_stats_v6(wins DESC NULLS LAST,identity_key);
CREATE INDEX IF NOT EXISTS horse_list_stats_v6_expectation_idx ON racing_app.horse_list_stats_v6(expectation DESC NULLS LAST,identity_key);

CREATE MATERIALIZED VIEW IF NOT EXISTS racing_app.jockey_list_stats_v7 AS
WITH kept AS (SELECT * FROM racing_app.race_start_history_v7),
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
WITH NO DATA;
CREATE UNIQUE INDEX IF NOT EXISTS jockey_list_stats_v7_identity_idx ON racing_app.jockey_list_stats_v7(region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v7_win_rate_idx ON racing_app.jockey_list_stats_v7(win_rate DESC NULLS LAST,region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v7_wins_idx ON racing_app.jockey_list_stats_v7(wins DESC NULLS LAST,region,name);
CREATE INDEX IF NOT EXISTS jockey_list_stats_v7_expectation_idx ON racing_app.jockey_list_stats_v7(expectation DESC NULLS LAST,region,name);


-- Only lightweight view definitions are installed at startup. Existing v5 statistics
-- remain readable before the new snapshots have been populated.
CREATE OR REPLACE VIEW racing_app.horse_list_stats_legacy_read AS
SELECT s.*,o.overseas,
 CASE WHEN h.source_id IN (1,2,3) AND upper(btrim(h.sex))='M' THEN '牝'
      ELSE COALESCE(racing_app.horse_sex_label(f.sex),racing_app.horse_sex_label(h.sex)) END AS sex,
 1::bigint AS alias_count, COALESCE(f.provider='nar',false) AS has_nar
FROM racing_app.horse_list_stats_v5 s
LEFT JOIN racing_app.horse_origin_stats o USING(identity_key)
LEFT JOIN horse_racing.horses h ON h.horse_id=CASE WHEN s.identity_key LIKE 'H:%'
 THEN substring(s.identity_key FROM 3)::bigint END
LEFT JOIN racing_app.horses f ON f.provider=CASE WHEN s.identity_key LIKE 'F:%'
 THEN (substring(s.identity_key FROM 3)::jsonb)->>0 END
 AND f.horse_key=CASE WHEN s.identity_key LIKE 'F:%' THEN (substring(s.identity_key FROM 3)::jsonb)->>1 END;
