-- NAR monthly progress and lossless source metadata (only user-triggered import changes data).
CREATE TABLE IF NOT EXISTS racing_app.nar_import_month (
 month_start date NOT NULL, kind text NOT NULL CHECK(kind IN ('RACE','ODDS')),
 status text NOT NULL CHECK(status IN ('RUNNING','COMPLETE','FAILED')),
 records integer NOT NULL DEFAULT 0, message text, updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(month_start,kind)
);
CREATE TABLE IF NOT EXISTS racing_app.nar_race_extra (
 race_key text PRIMARY KEY, race_data jsonb NOT NULL, payback_data jsonb
);
CREATE TABLE IF NOT EXISTS racing_app.nar_entry_extra (
 race_key text NOT NULL, horse_key text NOT NULL, source_data jsonb NOT NULL,
 PRIMARY KEY(race_key,horse_key)
);

-- Prevent a corrected/missing birth date from silently creating two runners in one slot.
CREATE UNIQUE INDEX IF NOT EXISTS nar_entry_slot_unique ON racing_app.entries(race_key,horse_number)
 WHERE provider='nar' AND horse_number IS NOT NULL;

-- Keep every available final win-odds value even when an old entry/result is missing.
CREATE TABLE IF NOT EXISTS racing_app.nar_win_odds (
 race_key text NOT NULL, horse_number integer NOT NULL, win_odds numeric NOT NULL CHECK(win_odds>=1),
 PRIMARY KEY(race_key,horse_number)
);
