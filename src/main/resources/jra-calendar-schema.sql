-- Existing race and horse tables remain unchanged. No invented race numbers.
ALTER TABLE racing_app.feed_settings DROP CONSTRAINT IF EXISTS feed_settings_mode_check;
ALTER TABLE racing_app.feed_settings ADD CONSTRAINT feed_settings_mode_check CHECK(mode IN ('http','file','jra'));
CREATE TABLE IF NOT EXISTS racing_app.jra_calendar_events (
 calendar_year integer NOT NULL,
 event_key text NOT NULL,
 event_date date NOT NULL,
 event_type text NOT NULL CHECK(event_type IN ('MEETING','GRADE')),
 racecourse text,
 event_name text NOT NULL,
 source_url text NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(calendar_year,event_key)
);
CREATE INDEX IF NOT EXISTS jra_calendar_date_idx ON racing_app.jra_calendar_events(event_date);

-- Tracks fully fetched official results to avoid downloading them every day.
CREATE TABLE IF NOT EXISTS racing_app.jra_web_imports (
 provider text NOT NULL,
 result_token text NOT NULL,
 odds_complete boolean NOT NULL DEFAULT false,
 fetched_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(provider,result_token)
);

-- A manual annual import can resume after the bounded request budget, failure or restart.
ALTER TABLE racing_app.jra_web_imports ADD COLUMN IF NOT EXISTS annual_generation uuid;
CREATE TABLE IF NOT EXISTS racing_app.jra_annual_progress (
 provider text NOT NULL,
 calendar_year integer NOT NULL,
 generation uuid NOT NULL,
 completed_mask integer NOT NULL DEFAULT 0,
 PRIMARY KEY(provider,calendar_year)
);

-- Independent checkpoints for a manually selected range (do not reset the annual checkpoint).
CREATE TABLE IF NOT EXISTS racing_app.jra_period_progress (
 provider text NOT NULL,
 calendar_year integer NOT NULL,
 from_month integer NOT NULL CHECK(from_month BETWEEN 1 AND 12),
 to_month integer NOT NULL CHECK(to_month BETWEEN from_month AND 12),
 generation uuid NOT NULL UNIQUE,
 completed_mask integer NOT NULL DEFAULT 0,
 PRIMARY KEY(provider,calendar_year,from_month,to_month)
);
CREATE TABLE IF NOT EXISTS racing_app.jra_period_checks (
 generation uuid NOT NULL REFERENCES racing_app.jra_period_progress(generation) ON DELETE CASCADE,
 result_token text NOT NULL,
 PRIMARY KEY(generation,result_token)
);
