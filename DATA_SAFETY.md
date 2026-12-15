# Data safety: migrations & backups

App updates must never clear user data. This file describes the layers that
guarantee that, and the checklist for changing the database schema.

## Why this exists

The Room database (`ai_social_media_offline.db`, currently **v10**) was
previously built with `fallbackToDestructiveMigration(dropAllTables = true)`
and `exportSchema = false`. Any schema change — e.g. v7 → v8 dropping two
`history_entries` columns — silently dropped every table: profile, cast,
posts, DMs, history, and all save slots. The destructive fallback is gone;
in its place are explicit migrations, pre-migration snapshots, and backups.

## Layer 1 — Explicit migrations, no destructive fallback

`AiSocialMediaDatabase` registers `ALL_MIGRATIONS`
(`data/local/DatabaseMigrations.kt`) and nothing else:

- **7 → 8** (`MIGRATION_7_8`): recreates `history_entries` without the
  dropped `diceRollEnabled` / `d20Value` columns, copying every surviving
  column. (This is the exact v7 → v8 change in git history.)
- **8 → 9** (`MIGRATION_8_9`): recreates `ai_characters` without the dropped
  `personalityPrompt` column, merging its text into `loreDescription` (the
  Description, where personality/voice now lives) and copying every other
  column unchanged.
- **9 → 10**: `social_posts`, `post_comments`, `direct_messages` and
  `history_entries` gain a `dayIndex` column (simulation day, 1-based per
  save slot). The four tables are recreated with the exact v10 CREATE
  statements and every row stamped day 1; the repository then backfills
  real day numbers from `createdAt` calendar dates on first launch (and
  when an old-format slot snapshot or backup is loaded).
- **1–6 → 10** (`dataPreservingMigration`): v1–v6 predate schema export, so
  their exact schemas are not in the repo. Instead of guessing, the salvage
  migration introspects the actual tables: each v10 table is recreated and
  every column present in the old table is copied across (a legacy
  `personalityPrompt` column is likewise merged into `loreDescription`);
  columns the old schema never had get their entity default. A v3 install
  therefore keeps its profile, cast, posts, DMs and save slots instead of
  being wiped.
- **Any other hop** (including downgrades to an older build): Room throws
  and the app refuses to open the database with the file untouched, rather
  than wiping it. Reinstalling the newer build (or a fixed build) recovers
  access; a pre-migration snapshot and zip backups also exist (below).

`exportSchema = true` now writes `app/schemas/.../<version>.json` at build
time — commit those files. They are the source of truth for writing and
testing future migrations.

### Changing the schema (checklist)

1. Change the entities, then bump `CURRENT_DB_VERSION` in
   `DatabaseMigrations.kt` **and** the `@Database(version = ...)` together
   (the annotation references the const, so they cannot drift silently —
   a mismatch fails compilation, not users).
2. Write `Migration(old, new)`:
   - additive column/table: one `ALTER TABLE ... ADD COLUMN` / `CREATE TABLE`;
   - dropped/renamed column, type or nullability change: recreate the table
     with the new CREATE statement (copy it from the generated
     `AiSocialMediaDatabase_Impl`), `INSERT INTO ... SELECT` the surviving
     columns from the renamed old table, then drop the old table.
3. Add it to `ALL_MIGRATIONS`. **Never** re-add
   `fallbackToDestructiveMigration`.
4. Add a case to `DatabaseMigrationTest` that builds the previous version's
   file, opens it through the real builder + migrations, and asserts the
   rows survive.
5. Build once so the new schema JSON is generated, and commit it.

## Layer 2 — Pre-migration raw snapshots

Before Room opens a database whose version differs from the running build,
`DatabaseSnapshots.snapshotBeforeMigration` checkpoints the WAL and copies
the raw `.db` (plus sidecars) to `files/backups/pre-migration-v<old>-to-v<new>-<timestamp>.db`
(newest 5 kept). If a future migration ever misbehaves, the exact
pre-upgrade bytes are still on the device (debug builds:
`adb shell run-as com.free.aisocialmedia.sim cat files/backups/...`).

## Layer 3 — Automatic zip backups (on-device)

`BackupManager.createInternalBackup` writes full backups to
`files/backups/backup-<reason>-<timestamp>.zip`, taken:

- **every time a save slot saves** (`saveCurrentToSlot` / `startFreshInSlot`
  in the repository, in the background after the save commits),
- **before an app update** is handed to the system installer,
- **before every restore** (so a restore can be undone by restoring the
  automatic backup taken just before it),
- **before a timeline reset** from the Menu (Menu → Reset Timeline), so a
  reset can likewise be undone by restoring that backup,
- **weekly** in the background while the app is used (if nothing recent),
- **manually** via "Back up now" in Settings.

At most **10** on-device backups are kept in total: when a new backup is
about to be written at the cap, the oldest one is auto-deleted first.
(Raw pre-migration database snapshots from Layer 2 are separate and keep
their own newest-5 cap.)

Settings → Backup & Data includes a **backup manager**: every on-device
backup listed newest-first with its reason (slot save, before update,
before restore, weekly, manual), date and size, with per-backup
**Restore** (behind the usual confirmation) and **Delete** actions.

## Layer 4 — Export / restore files (user-kept copies)

Settings → Backup & Data → **Export backup file…** writes a portable zip
(system file picker); **Restore from file…** imports one:

```
backup.json        manifest (format/db/app versions, counts, timestamp)
                   + live workspace + every save slot + all preferences
media/<basename>   every referenced avatar/post photo that exists on disk
```

- Includes settings **and API keys** — keep the file private.
- Restore asks for confirmation (date, version, counts) and replaces the
  live workspace, the whole save-slot table and all preferences, then
  remaps photo paths to the new install's media directory by basename
  (paths to files that exist nowhere are dropped to placeholders).
  Zip entries are reduced to basenames, so a crafted archive cannot write
  outside the media directory.
- Backups from an older database version restore into this build (missing
  fields get defaults); backups from a **newer** database version than the
  app are refused with an explanation instead of silently losing fields.

## Layer 5 — Android Auto Backup

`allowBackup` rules (`backup_rules.xml` / `data_extraction_rules.xml`) back
up the database directory as a whole (main file + WAL sidecars, so no
uncheckpointed frames are lost) and the files directory (preferences,
media, on-device backups); cache — including downloaded update APKs — is
excluded. A cloud/device restore onto a newer build passes through the
normal migration path (with a pre-migration snapshot first).

## Known limits

- The v1–v6 salvage migration matches columns **by name**: if an ancient
  build renamed a column or a whole table, that data takes the new column's
  default instead of being carried over. Tables unknown to v10 are dropped.
  (Still strictly better than the previous behaviour: total wipe.)
- Media files already deleted from disk before a backup are not in the zip;
  on restore their references become placeholders.
- Automatic backups and pre-migration snapshots live in app-private
  storage: they survive in-place app updates, but not uninstall/clear-data.
  Export a file (Layer 4) for a copy that survives those.
