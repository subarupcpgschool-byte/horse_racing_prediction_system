-- Import previous horse_racing schema first. This application never modifies it.
CREATE SCHEMA IF NOT EXISTS racing_app;
CREATE TABLE IF NOT EXISTS racing_app.horses (
 provider text NOT NULL, horse_key text NOT NULL, name text NOT NULL, sex text,
 birth_year integer, registered_on date, sire_name text, dam_name text,
 legacy_horse_id bigint REFERENCES horse_racing.horses(horse_id),
 updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(provider,horse_key)
);
CREATE TABLE IF NOT EXISTS racing_app.races (
 provider text NOT NULL, race_key text NOT NULL, race_date date NOT NULL, racecourse text NOT NULL,
 race_number integer NOT NULL CHECK(race_number>0), race_name text, surface text, distance_m integer,
 going text, start_at timestamptz, status text NOT NULL DEFAULT 'SCHEDULED'
 CHECK(status IN ('SCHEDULED','FINAL','CANCELLED')),
 updated_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(provider,race_key)
);
CREATE INDEX IF NOT EXISTS app_race_date_idx ON racing_app.races(race_date);
CREATE TABLE IF NOT EXISTS racing_app.entries (
 provider text NOT NULL, race_key text NOT NULL, horse_key text NOT NULL,
 frame_number integer, horse_number integer, jockey text, trainer text, carried_weight numeric,
 status text NOT NULL DEFAULT 'ENTERED' CHECK(status IN ('ENTERED','SCRATCHED','CANCELLED')),
 updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(provider,race_key,horse_key),
 FOREIGN KEY(provider,race_key) REFERENCES racing_app.races(provider,race_key),
 FOREIGN KEY(provider,horse_key) REFERENCES racing_app.horses(provider,horse_key)
);
CREATE TABLE IF NOT EXISTS racing_app.results (
 provider text NOT NULL, race_key text NOT NULL, horse_key text NOT NULL,
 finish_raw text NOT NULL, race_time text, body_weight numeric, final_odds numeric,
 updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(provider,race_key,horse_key),
 FOREIGN KEY(provider,race_key,horse_key) REFERENCES racing_app.entries(provider,race_key,horse_key)
);
CREATE INDEX IF NOT EXISTS app_result_horse_idx ON racing_app.results(provider,horse_key);
CREATE TABLE IF NOT EXISTS racing_app.odds (
 provider text NOT NULL, race_key text NOT NULL, horse_key text NOT NULL,
 observed_at timestamptz NOT NULL, win_odds numeric NOT NULL CHECK(win_odds>=1),
 PRIMARY KEY(provider,race_key,horse_key,observed_at),
 FOREIGN KEY(provider,race_key,horse_key) REFERENCES racing_app.entries(provider,race_key,horse_key)
);
CREATE TABLE IF NOT EXISTS racing_app.sync_runs (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, provider text NOT NULL, task text NOT NULL,
 started_at timestamptz NOT NULL DEFAULT now(), finished_at timestamptz,
 status text NOT NULL, records integer NOT NULL DEFAULT 0, message text
);
CREATE INDEX IF NOT EXISTS app_sync_run_idx ON racing_app.sync_runs(provider,task,started_at DESC);
