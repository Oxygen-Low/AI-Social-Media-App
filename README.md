# AI Social Media

An AI social-media simulator for Android: build a universe, cast of accounts,
feed, DMs, and events — all generated and remembered locally.

## Download

Grab the latest signed APK from
[GitHub Releases](https://github.com/Oxygen-Low/AI-Social-Media-App/releases).
Installs from there check GitHub Releases on launch and offer a one-tap
in-place update when a newer signed build is published
(Global Settings → App Updates; see [RELEASING.md](RELEASING.md)).

## Your data survives updates

Updates migrate the local database in place — never wipe it — and a full
backup is taken automatically every time a save slot saves (the 10 most
recent on-device backups are kept; older ones are auto-deleted), plus
before installs, restores and migrations. Manage/restore/delete those
backups, or export/import a portable backup file (all save slots,
settings, API keys and photos), from Global Settings → Backup & Data.
Details,
including the developer checklist for schema changes, are in
[DATA_SAFETY.md](DATA_SAFETY.md).

## Building locally

Requires JDK 21 and the Android SDK (platform `android-36.1`,
build-tools `36.0.0`).

```powershell
.\gradlew.bat assembleDebug        # debug APK (app\build\outputs\apk\debug\)
.\gradlew.bat testDebugUnitTest    # unit tests
```

A signed release build needs an upload keystore — create one and wire up
the env vars / GitHub secrets exactly as described in
[RELEASING.md](RELEASING.md#1-signing-key--create-it-once-then-add-github-secrets);
the same file covers publishing a release (every push to `main` publishes
automatically; `versionCode` is auto-incremented from the previous release).
