-- Zayn Play API — D1 schema.
-- All timestamps are INTEGER Unix seconds.
-- Run once after creating the database:
--   npx wrangler d1 execute zayn-play-db --file=schema.sql
-- (or paste into the Cloudflare dashboard: Workers & Pages -> D1 ->
--  zayn-play-db -> Console.)

CREATE TABLE IF NOT EXISTS users (
  id         TEXT PRIMARY KEY,
  email      TEXT UNIQUE NOT NULL,
  name       TEXT,    -- display name, required at sign-up
  mobile_number TEXT, -- required at sign-up; loosely validated by the Worker
                      -- (optional leading +, digits/spaces/dashes, 7-15 digits).
                      -- Collected only — never OTP-verified (no SMS on the
                      -- free tier); only the email is verified, via OTP.
  birth_date TEXT,    -- required at sign-up, YYYY-MM-DD, not in the future.
                      -- Stores the full date of birth (replaces birth_year:
                      -- age is derived from it, so it stays correct).
  photo_key  TEXT,    -- R2 key of the profile photo, optional — the photo
                      -- is optional at sign-up and is NOT sent to the server
                      -- then (no R2 bucket yet); set later via POST /photo.
  sex        TEXT CHECK (sex IS NULL OR sex IN ('male', 'female')),
                      -- required at sign-up; male or female only.
  created_at INTEGER NOT NULL
);
-- Exactly five profile fields (user decision 2026-11-29): name,
-- mobile_number, email, sex, birth_date — plus the optional photo.
-- Do not add another profile column without the user's pick.
-- NOTE: birth_year was removed (replaced by birth_date). A live database
-- created from the old schema.sql still has it — see README-deploy.md
-- section 2b for the migration; the Worker never reads or writes it.

-- OTP codes. email is the primary key: one pending code per email.
-- Only the SHA-256 hash of the code is stored — never the plain code.
-- request_count / window_start implement the "max 5 OTP requests per email
-- per hour" rate limit on that single row (see worker.js otpRequestAllowed).
CREATE TABLE IF NOT EXISTS otp_codes (
  email         TEXT PRIMARY KEY,
  code_hash     TEXT NOT NULL,
  purpose       TEXT NOT NULL CHECK (purpose IN ('login', 'signup')),
                      -- why the code was requested: 'login' or 'signup'.
                      -- Stored on request; handleOtpVerify enforces it as
                      -- defense-in-depth (a login code must never create
                      -- a user). Strict login (user decision 2026-11-29)
                      -- intentionally reveals whether an email is
                      -- registered: login for an unknown email returns
                      -- 404 account_not_found, signup for an existing
                      -- email returns 409 account_exists, and in both
                      -- cases no OTP is sent and no row is created.
  expires_at    INTEGER NOT NULL, -- now + 600s (10 minutes)
  attempts      INTEGER NOT NULL DEFAULT 0, -- verify attempts; max 5
  requested_at  INTEGER NOT NULL,
  request_count INTEGER NOT NULL DEFAULT 1, -- requests in the current hour window
  window_start  INTEGER NOT NULL,            -- start of the current hour window
  -- Sign-up profile fields, stored at OTP-request time (signup purpose
  -- only; NULL for login rows). handleOtpVerify creates the user from
  -- these four — the account is created at verify, not before.
  name          TEXT,
  mobile_number TEXT,
  sex           TEXT CHECK (sex IS NULL OR sex IN ('male', 'female')),
  birth_date    TEXT
);

-- Sessions. id is the SHA-256 hash of the session token — the plain token
-- is never stored. A session is valid only while revoked = 0 and its
-- embedded expiry (now + 30 days) has not passed.
CREATE TABLE IF NOT EXISTS sessions (
  id         TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL REFERENCES users(id),
  expires_at INTEGER NOT NULL,
  revoked    INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user_id ON sessions(user_id);

-- Sync snapshots. snapshot is the raw request body text, stored verbatim
-- (never parsed/re-serialised) so GET /sync returns it byte-for-byte.
CREATE TABLE IF NOT EXISTS backups (
  user_id    TEXT PRIMARY KEY REFERENCES users(id),
  snapshot   TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);

-- Owner provider ON/OFF control (V2.1.9, user decision 2026-11-29).
-- The owner toggles providers ON/OFF from the admin panel; the app
-- fetches GET /providers on launch and shows only the ON ones.
-- A provider row is one extension from one repo:
--   provider_key  stable id = <repo slug>::<extension internalName>
--                 (e.g. "zayn-play-repo::CastleTvProvider"). The app
--                 matches a provider by internal_name, not by key.
--   internal_name the extension's internalName from the repo's
--                 plugins.json (e.g. "CastleTvProvider", "CNC Verse").
--   name          display name (plugins.json "name", falls back to
--                 internalName).
--   repo_url      the final repo.json URL the provider came from
--                 (NULL for a manually added provider — no repo gate).
--   repo_name     the repo's display name from its repo.json ("name").
--   enabled       1 = the owner turned this provider ON, 0 = OFF.
--                 A provider is active for users only when enabled = 1
--                 AND its repo is enabled too (see repos table).
--   sort_order    display order (seed/load order within its repo).
CREATE TABLE IF NOT EXISTS provider_controls (
  provider_key TEXT PRIMARY KEY,
  name         TEXT NOT NULL,
  internal_name TEXT NOT NULL,
  repo_url     TEXT,
  repo_name    TEXT,
  enabled      INTEGER NOT NULL DEFAULT 0,
  sort_order   INTEGER NOT NULL DEFAULT 0,
  updated_at   INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_provider_controls_repo ON provider_controls(repo_url);

-- Loaded repos, one row per repo.json URL. A repo has its own enabled
-- flag (user decision 2026-11-29): repo OFF hides ALL of its providers
-- from GET /providers even when a provider row is individually ON;
-- repo ON leaves the decision to the per-provider toggles. The curated
-- official repo seeds enabled = 1; a newly loaded repo seeds enabled = 0
-- (the owner reviews it, turns the repo ON, then picks providers).
-- Providers with repo_url NULL (manually added) have no repo row and
-- are never gated by a repo flag.
CREATE TABLE IF NOT EXISTS repos (
  repo_url   TEXT PRIMARY KEY,
  repo_name  TEXT NOT NULL,
  enabled    INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL
);
