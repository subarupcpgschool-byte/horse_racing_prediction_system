-- psql ONLY. Use a dedicated empty database, never the production horses_db.
-- Run from any directory: psql -v ON_ERROR_STOP=1 -d horse_list_test -f tests/jockey-list-smoke.sql
BEGIN;
CREATE SCHEMA horse_racing;
CREATE TABLE horse_racing.horses (
 horse_id bigint PRIMARY KEY, horse_name text NOT NULL, estimated_birth_year smallint,
 deregistration_date date, source_id smallint NOT NULL DEFAULT 4
);
CREATE TABLE horse_racing.races (
 race_id bigint PRIMARY KEY, source_id smallint NOT NULL, race_date date NOT NULL,
 racecourse text, race_number_raw text
);
CREATE TABLE horse_racing.race_results (
 race_id bigint NOT NULL, horse_id bigint NOT NULL, finish_raw text, jockey text, body_weight_raw text,
 PRIMARY KEY (race_id,horse_id)
);
\ir ../src/main/resources/schema.sql
INSERT INTO horse_racing.horses VALUES
(1,'A',2022,NULL,4),(2,'B',2020,'2024-01-01',4),(3,'C',2022,NULL,4),(4,'D',2022,NULL,4),(5,'Overseas test',2022,NULL,1);
INSERT INTO horse_racing.races VALUES
(1,4,'2021-01-01','中山','1'),(2,4,'2021-01-02','中山','1'),
(3,2,'2021-01-03','中山','1'),(4,4,'2021-01-04','中山','1');
-- Race 1 has three actual starters (D scratched). A=16 points, B=5, C=-20.
-- Race 2 has two starters, A=0, C=8.
-- Race 3 is a partial historical dataset: rank score must be NULL.
-- Race 4 has an ambiguous result: no position score.
INSERT INTO horse_racing.race_results VALUES
(1,1,'1','騎手A','450'),(1,2,'2','騎手B','440'),(1,3,'失','騎手C','430'),(1,4,'取','騎手D',NULL),
(2,1,'2','騎手E','460'),(2,3,'1','騎手C','435'),
(3,1,'5','騎手A',NULL),(4,1,'1','騎手A',NULL),(4,3,'**','騎手C',NULL);
-- A later feed mirrors race 1, exact horse identity links prevent double counting.
ALTER TABLE racing_app.horses ADD COLUMN IF NOT EXISTS retired boolean;
INSERT INTO racing_app.horses(provider,horse_key,name,legacy_horse_id,retired) VALUES
('test','a','A',1,false),('test','b','B',2,true),('test','c','C',3,false),
('test','extra','Live DQ',NULL,true),('test','other','Live rank',NULL,false);
INSERT INTO racing_app.races(provider,race_key,race_date,racecourse,race_number,status) VALUES
('test','mirror','2021-01-01','中山',1,'FINAL'),
('test','new','2026-01-01','京都',2,'FINAL');
INSERT INTO racing_app.entries(provider,race_key,horse_key,jockey,status) VALUES
('test','mirror','a','騎手A','ENTERED'),('test','mirror','b','騎手B','ENTERED'),('test','mirror','c','騎手C','ENTERED'),
('test','new','extra','騎手X','ENTERED'),('test','new','other','騎手Y','ENTERED');
INSERT INTO racing_app.results(provider,race_key,horse_key,finish_raw,body_weight) VALUES
('test','mirror','a','1',450),('test','mirror','b','2',440),('test','mirror','c','DSQ',430),
('test','new','extra','DSQ',470),('test','new','other','1',480);
ALTER TABLE horse_racing.races ADD COLUMN distance_raw text;
UPDATE horse_racing.races SET distance_raw=CASE race_id WHEN 1 THEN '1600m' WHEN 2 THEN '1800' ELSE '2000' END;
UPDATE racing_app.races SET distance_m=CASE race_key WHEN 'mirror' THEN 1600 ELSE 2400 END;
\ir ../src/main/resources/horse-list-schema.sql
DO $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE identity_key='H:1'
     AND starts=4 AND wins=2 AND win_rate=50 AND total_score=16 AND scored_runs=2 AND race_average=8 AND expectation=8+age_points AND preferred_distances='1位: 1600m (2点) / 2位: 1800m (0点)'
     AND body_weight=460 AND body_weight_date='2021-01-02' AND jockeys LIKE '%騎手A%' AND jockeys LIKE '%騎手E%') THEN
   RAISE EXCEPTION 'A stats mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE identity_key='H:3' AND starts=2 AND total_score=-12 AND scored_runs=2 AND race_average=-6 AND expectation=-6+age_points) THEN
   RAISE EXCEPTION 'C disqualification mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE identity_key='H:2' AND retired=true) THEN
   RAISE EXCEPTION 'Retirement mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE name='Live DQ' AND retired=true AND starts=1 AND wins=0 AND expectation=-20) THEN
   RAISE EXCEPTION 'Live DQ mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE name='Live rank' AND retired=false AND starts=1 AND wins=1 AND expectation=8) THEN
   RAISE EXCEPTION 'Live rank mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_list_stats_v5 WHERE identity_key='H:4' AND starts=0 AND win_rate IS NULL AND race_average IS NULL AND expectation=age_points) THEN
   RAISE EXCEPTION 'Scratched race mismatch';
 END IF;
END $$;
\ir ../src/main/resources/jockey-list-schema.sql
DO $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_origin_stats WHERE identity_key='H:1' AND overseas=false) OR
    NOT EXISTS (SELECT 1 FROM racing_app.horse_origin_stats WHERE identity_key='H:5' AND overseas=true) THEN
   RAISE EXCEPTION 'Horse origin mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE region='DOMESTIC' AND name='騎手A'
     AND starts=2 AND wins=2 AND total_score=16 AND expectation=16 AND scored_runs=1 AND preferred_distances='1位: 1600m (2点)') THEN
   RAISE EXCEPTION 'Jockey A score or dedup mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE region='DOMESTIC' AND name='騎手C'
     AND starts=2 AND wins=1 AND disqualifications=1 AND total_score=-12 AND expectation=-12 AND scored_runs=2) THEN
   RAISE EXCEPTION 'Jockey C score mismatch';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE region='OVERSEAS' AND name='騎手A'
     AND starts=1 AND expectation IS NULL AND scored_runs=0) THEN
   RAISE EXCEPTION 'Partial historical field scored';
 END IF;
 IF EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE name='騎手D') THEN
   RAISE EXCEPTION 'Scratched horse counted as a jockey start';
 END IF;
 IF NOT EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE region='UNKNOWN' AND name='騎手X'
     AND starts=1 AND disqualifications=1 AND expectation=-20) OR
    NOT EXISTS (SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE region='UNKNOWN' AND name='騎手Y'
     AND starts=1 AND wins=1 AND expectation=8) THEN
   RAISE EXCEPTION 'Live jockey score mismatch';
 END IF;
END $$;
-- Explicit feed origin overrides legacy source-origin classification.
UPDATE racing_app.horses SET overseas=true WHERE provider='test' AND horse_key='a';
REFRESH MATERIALIZED VIEW racing_app.horse_origin_stats;
DO $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM racing_app.horse_origin_stats WHERE identity_key='H:1' AND overseas=true) THEN
   RAISE EXCEPTION 'Explicit origin override mismatch';
 END IF;
END $$;
ROLLBACK;
