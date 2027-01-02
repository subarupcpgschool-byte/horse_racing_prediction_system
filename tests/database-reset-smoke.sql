-- Run in a dedicated empty test database, e.g. psql -v ON_ERROR_STOP=1 -d horse_reset_test -f tests/database-reset-smoke.sql
-- This fixture is rolled back and does not target application schemas.
BEGIN;
CREATE SCHEMA reset_smoke;
CREATE TABLE reset_smoke.parent(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY);
CREATE TABLE reset_smoke.child(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,parent_id bigint NOT NULL REFERENCES reset_smoke.parent(id));
INSERT INTO reset_smoke.parent DEFAULT VALUES;
INSERT INTO reset_smoke.child(parent_id) VALUES (1);
CREATE MATERIALIZED VIEW reset_smoke.current_stats AS SELECT id FROM reset_smoke.parent;
CREATE MATERIALIZED VIEW reset_smoke.old_stats AS SELECT id FROM reset_smoke.parent;
SAVEPOINT before_reset;
TRUNCATE TABLE ONLY reset_smoke.parent, ONLY reset_smoke.child RESTART IDENTITY RESTRICT;
REFRESH MATERIALIZED VIEW reset_smoke.current_stats WITH NO DATA;
REFRESH MATERIALIZED VIEW reset_smoke.old_stats WITH NO DATA;
REFRESH MATERIALIZED VIEW reset_smoke.current_stats;
DO $$
BEGIN
 IF EXISTS(SELECT 1 FROM reset_smoke.parent) OR EXISTS(SELECT 1 FROM reset_smoke.child)
    OR EXISTS(SELECT 1 FROM reset_smoke.current_stats) THEN RAISE EXCEPTION 'data remaining'; END IF;
 IF (SELECT ispopulated FROM pg_matviews WHERE schemaname='reset_smoke' AND matviewname='old_stats') THEN RAISE EXCEPTION 'old snapshot still populated'; END IF;
END $$;
INSERT INTO reset_smoke.parent DEFAULT VALUES;
DO $$ BEGIN IF NOT EXISTS(SELECT 1 FROM reset_smoke.parent WHERE id=1) THEN RAISE EXCEPTION 'identity not restarted'; END IF; END $$;
ROLLBACK TO SAVEPOINT before_reset;
DO $$ BEGIN IF NOT EXISTS(SELECT 1 FROM reset_smoke.child WHERE parent_id=1) THEN RAISE EXCEPTION 'rollback failed'; END IF; END $$;
ROLLBACK;
