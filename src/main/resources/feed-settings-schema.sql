-- Settings saved per stable data provider; tokens and admin passwords stay outside the database.
CREATE TABLE IF NOT EXISTS racing_app.feed_settings (
 provider text PRIMARY KEY,
 mode text NOT NULL CHECK(mode IN ('http','file')),
 base_url text NOT NULL DEFAULT '',
 directory text NOT NULL DEFAULT './feed',
 updated_at timestamptz NOT NULL DEFAULT now()
);
