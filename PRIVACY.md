# Privacy Policy — Zayn Play

Last updated: 24 December 2026

Zayn Play is a free streaming app. This policy explains what
information the app collects, where it is stored, and who can see it.
It describes the app as it actually works today.

## Account and sign-in

- An account is required to use Zayn Play. There is **no guest mode**.
- Sign-in is by **email one-time code (OTP) only**. There is no
  password, no Google sign-in, and no other social login. We never
  receive data from Google about you, and the app does not use Google
  Drive.
- To create an account you provide: **name, email address, mobile
  number, date of birth, and sex**. A profile photo is optional.
- Only the email address is verified, by the one-time code. The mobile
  number is collected as given; it is not verified and no SMS is sent
  to it.
- The one-time code is sent to your email through Gmail (Google's mail
  service), so Google processes your email address and the code in
  order to deliver that message. On our server the code itself is not
  stored — only a hash of it, which expires after 10 minutes.
- After sign-in, the app holds a session token on your device in
  encrypted storage. The server stores only a hash of that token.
  Sessions last up to 30 days unless you sign out or the account is
  banned or deleted.

## What syncs to our server

So that your data survives a reinstall and follows you to another
device, the app automatically syncs one snapshot of your app data to
Zayn Play's server (a Cloudflare Worker with a Cloudflare D1
database), tied to your account. The snapshot contains:

- your app **settings** (for example language, theme, playback and
  subtitle choices), including your **search history**;
- your **library / watchlist**, **watch history and playback
  progress**;
- your **downloads list** (titles and metadata only — not the
  downloaded files, and not the download links or their headers, which
  are removed before syncing);
- the **provider repositories** you added, which providers are on or
  off, their order, and any **custom sites** you added;
- your **profiles**: profile names and photos, each profile's own
  library, progress, providers and search history, and — for a
  PIN-locked profile — a salted hash of the PIN, never the PIN itself;
- your account **profile photo**, if you set one.

Your session token is never included in the snapshot.

Please note honestly: the snapshot is stored on the server in readable
form so the app can restore it and the admin tools below can work. It
is **not end-to-end encrypted**. It is protected by account sign-in —
another user cannot read your snapshot — but it is not hidden from the
server operator.

The app also reports your **app version** to the server when it checks
your account status, and for some providers it sends **title
identifiers** (not your identity) to our server to look up the real
title of a movie or show. Update checks contact GitHub (and our
server's copy of the same update information) to see whether a newer
version exists.

## What the admin can see and do

Zayn Play is run by its owner, who has admin tools for support and
abuse handling. Through them the owner can see, for each account:

- the account details you gave at sign-up (name, email, mobile
  number, date of birth, sex), sign-up, last-login and last-sync
  times, whether a photo is set, and the reported app version;
- the synced data listed above — including **watch history, library,
  downloads list, search history, settings, provider repositories and
  provider on/off state**, and profile names (whether a profile has a
  PIN or photo is shown; the PIN itself and its hash are not shown).

The owner can also, through the admin tools: ban or unban an account,
delete an account, and change a user's provider repositories and
provider on/off state (for example to fix a broken setup). Admin
changes apply in the app when it next connects.

## Data on your device

Your settings, library, history, downloads and profile data are also
stored on your device. Downloaded video files stay on your device
(for example in `Download/Zayn Play`); they are never uploaded.

If you use Backup & Restore, the app writes a backup file to the
folder you choose on your device. That file contains most of the
snapshot data above, but with your profile photo, profile PIN hashes
and session token removed. Anyone who can read that file can read its
contents, so keep it somewhere private. Automatic backup, if you turn
it on, writes the same kind of file on a schedule.

## Video content and third parties

Zayn Play does not host videos. Providers are not built in: you add a
provider repository yourself, and the posters, details and video come
from the third-party providers you choose. When the app contacts a
provider, that provider sees your device's IP address and the request
itself, as any website would, and its own privacy policy applies.
Only add repositories you trust.

The app contains no advertising, analytics or tracking SDKs. We do
not sell your personal information, and we do not share it with
advertisers. Apart from the services named in this policy (Cloudflare
for our server, Gmail for delivering sign-in codes, GitHub for app
updates, and the providers you choose), your data is not sent to
third parties.

## How long data is kept, and deleting it

Account and snapshot data is kept until the account is deleted.
One-time codes expire after 10 minutes; sessions expire after 30 days
or when revoked.

There is currently **no delete-account button inside the app**. To
delete your account and its server data, email us at the address
below from your account's email address, and the owner will delete it
through the admin tools. Deletion removes your account record,
sessions, synced snapshot and any pending sign-in code from the
server.

Deleting the account does not delete data that only exists on your
device: downloaded files, backup files you saved, and the app's local
data remain until you delete them yourself (for example by clearing
the app's data or uninstalling).

## Changes

If this policy changes, the new version will be posted here with a new
date.

## Contact

Zayn Play — zaynplayofficial@gmail.com
