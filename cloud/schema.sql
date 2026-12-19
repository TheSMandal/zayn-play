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
  banned     INTEGER NOT NULL DEFAULT 0,
                      -- owner ban flag (V2.1.11, user decision
                      -- 2026-11-29): 1 = banned, cannot log in (OTP
                      -- request + verify return 403 account_banned).
                      -- Not a profile field — set only from the admin
                      -- panel (POST /admin/user/ban).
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

-- NOTE (V2.1.11, user decision 2026-11-29): the owner provider ON/OFF
-- control is GONE — provider_controls and repos tables were removed
-- (the Worker drops them on first owner stats call). Providers are
-- managed in each user's own app again, like before V2.1.9.

-- (v2.9.0) Last-good update manifest for the public
-- GET /app/update.json mirror. The Worker also creates this
-- table if not exists on first use, so existing databases need
-- no manual migration; it is listed here for completeness.
-- body is the validated update.json text verbatim; a row is
-- only ever replaced by an equal-or-newer version_code.
CREATE TABLE IF NOT EXISTS update_manifest (
  id           INTEGER PRIMARY KEY CHECK (id = 1),
  version_code INTEGER NOT NULL,
  body         TEXT NOT NULL,
  etag         TEXT NOT NULL,
  fetched_at   INTEGER NOT NULL
);
