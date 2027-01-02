-- Run only in a dedicated empty test database: psql -v ON_ERROR_STOP=1 -d horse_test -f tests/horse-identity-smoke.sql
BEGIN;
CREATE SCHEMA horse_racing;
CREATE TABLE horse_racing.horses(horse_id bigint PRIMARY KEY,horse_name text,estimated_birth_year smallint,sex text,deregistration_date date,source_id smallint,first_observed_race date,last_observed_race date);
CREATE TABLE horse_racing.races(race_id bigint PRIMARY KEY,race_date date,racecourse text,race_number_raw text,distance_raw text,race_name text,race_type text,source_id smallint);
CREATE TABLE horse_racing.race_results(race_id bigint,horse_id bigint,race_time_raw text,horse_number_raw text,body_weight_raw text,odds_raw text,jockey text,finish_raw text);
\ir ../src/main/resources/schema.sql
ALTER TABLE racing_app.horses ADD COLUMN retired boolean, ADD COLUMN overseas boolean;
ALTER TABLE racing_app.races ADD COLUMN overseas boolean, ADD COLUMN nar_field_complete boolean;
\ir ../src/main/resources/nar-schema.sql
INSERT INTO horse_racing.horses VALUES
 (1,'同名馬',2013,'牡','2018-01-01',4,'2015-01-01','2016-01-01'),
 (2,'同名馬',2020,'牡',NULL,4,'2023-01-01','2023-01-01'),
 (3,'別の馬',2020,'牝',NULL,4,'2023-01-01','2023-01-01');
INSERT INTO horse_racing.races VALUES (10,'2023-01-01','京都','1','1600m','テスト競走','芝',4);
INSERT INTO horse_racing.race_results VALUES
(10,2,'1:35.0','1','450','2.1','騎手A','1'),(10,3,'1:36.0','2','440','3.2','騎手B','2');
INSERT INTO racing_app.horses(provider,horse_key,name,sex,birth_year,retired) VALUES
 ('jra','JRA:1','同名馬','牡',2020,false),('jra','JRA:2','別の馬','牝',2020,false);
INSERT INTO racing_app.races(provider,race_key,race_date,racecourse,race_number,race_name,surface,distance_m,status,overseas) VALUES
 ('jra','duplicate','2023-01-01','京都',1,'テスト競走','芝',1600,'FINAL',false),
 ('jra','new','2024-01-01','京都',2,'次の競走','芝',1800,'FINAL',false);
INSERT INTO racing_app.entries(provider,race_key,horse_key,horse_number,jockey) VALUES
 ('jra','duplicate','JRA:1',1,'騎手A'),('jra','duplicate','JRA:2',2,'騎手B'),
 ('jra','new','JRA:1',1,'騎手C'),('jra','new','JRA:2',2,'騎手B');
INSERT INTO racing_app.results(provider,race_key,horse_key,finish_raw,race_time,body_weight,final_odds) VALUES
 ('jra','duplicate','JRA:1','1','1:35.0',450,2.1),('jra','duplicate','JRA:2','2','1:36.0',440,3.2),
 ('jra','new','JRA:1','2','1:45.0',455,2.2),('jra','new','JRA:2','1','1:44.0',445,3.3);
\ir ../src/main/resources/horse-list-schema.sql
\ir ../src/main/resources/jockey-list-schema.sql
\ir ../src/main/resources/race-detail-schema.sql
\ir ../src/main/resources/horse-identity-schema.sql
DO $$
BEGIN
 IF (SELECT count(*) FROM pg_matviews WHERE schemaname='racing_app' AND matviewname IN ('race_start_history_v7','horse_list_stats_v6','jockey_list_stats_v7') AND NOT ispopulated)<>3 THEN RAISE EXCEPTION 'startup should not populate snapshots'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.horse_list_stats_legacy_read WHERE identity_key='H:2' AND sex='牡' AND starts=1) THEN RAISE EXCEPTION 'fallback horse list'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.race_start_history_v6 WHERE identity_key='H:2') THEN RAISE EXCEPTION 'fallback history'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.jockey_list_stats_v6 WHERE name='騎手A') THEN RAISE EXCEPTION 'fallback jockey list'; END IF;
END $$;
-- Re-running initialization after the partially completed earlier release is safe.
\ir ../src/main/resources/horse-identity-schema.sql
-- Mapping is produced by the Java matcher (tested separately); exercise the SQL publication.
INSERT INTO racing_app.horse_identity_map VALUES
 ('F:'||jsonb_build_array('jra','JRA:1')::text,'H:2'),('F:'||jsonb_build_array('jra','JRA:2')::text,'H:3');
REFRESH MATERIALIZED VIEW racing_app.race_start_history_v7;
REFRESH MATERIALIZED VIEW racing_app.horse_list_stats_v6;
REFRESH MATERIALIZED VIEW racing_app.jockey_list_stats_v7;
DO $$
BEGIN
 IF (SELECT count(*) FROM pg_matviews WHERE schemaname='racing_app' AND matviewname IN ('race_start_history_v7','horse_list_stats_v6','jockey_list_stats_v7') AND ispopulated)<>3 THEN RAISE EXCEPTION 'snapshots should be populated'; END IF;
 IF (SELECT count(*) FROM racing_app.horse_list_stats_v6 WHERE name='同名馬')<>2 THEN RAISE EXCEPTION 'generation separation'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.horse_list_stats_v6 WHERE identity_key='H:2' AND starts=2 AND wins=1 AND sex='牡' AND alias_count=2 AND body_weight=455) THEN RAISE EXCEPTION 'merged stats'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.horse_list_stats_v6 WHERE identity_key='H:3' AND sex='牝' AND starts=2) THEN RAISE EXCEPTION 'female stats'; END IF;
 IF (SELECT count(*) FROM racing_app.race_start_history_v7 WHERE identity_key='H:2')<>2 THEN RAISE EXCEPTION 'duplicate race history'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.race_start_history_v7 WHERE identity_key='H:2' AND race_name='次の競走' AND jockey='騎手C' AND distance_m=1800 AND odds='2.2') THEN RAISE EXCEPTION 'history detail'; END IF;
 IF NOT EXISTS(SELECT 1 FROM racing_app.jockey_list_stats_v7 WHERE name='騎手A' AND starts=1) THEN RAISE EXCEPTION 'jockey double count'; END IF;
END $$;
-- Repeated startup must preserve the populated views, and later refresh can be concurrent.
\ir ../src/main/resources/horse-identity-schema.sql
REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.race_start_history_v7;
REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.horse_list_stats_v6;
REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.jockey_list_stats_v7;
ROLLBACK;
