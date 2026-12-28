# Releasing AI Social Media

AI Social Media is distributed as a signed APK attached to
[GitHub Releases](https://github.com/Oxygen-Low/AI-Social-Media-App/releases).
The APK installed from a release is updated in place by the in-app updater
(`com.example.update.AppUpdateRepository`), which checks the latest stable
release, downloads the new APK, verifies its SHA-256, and opens the system
installer.

## 1. Signing key — create it once, then add GitHub secrets

Nothing is pre-configured: no keystore exists in this repo and no signing
env vars are set. The Gradle build reads signing details from env vars
(`KEYSTORE_PATH`, `KEYSTORE_PASSWORD`/`STORE_PASSWORD`, `KEY_PASSWORD`,
`KEY_ALIAS`), and the release workflow fills those from GitHub Actions
secrets. You have to create the keystore and copy it into secrets first.

> **Losing this keystore or its password is permanent:** Android only
> installs an update over the existing app if it is signed with the *same*
> key. Back up `my-upload-key.jks` and the password outside this repo
> (password manager + offline copy). Never commit the `.jks` — it is
> gitignored.

### Windows (PowerShell, from the repo root)

```powershell
cd "D:\AI Social Media App"

# Create the upload keystore ONCE. Alias must be "upload" (matches
# app/build.gradle.kts). Remember the password — for a PKCS12 keystore the
# key password and store password are the same value.
keytool -genkeypair -v -storetype PKCS12 -keystore my-upload-key.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000

# Verify: shows the alias and the SHA-256 fingerprint of your upload key.
keytool -list -v -keystore my-upload-key.jks -alias upload
```

Then put it into GitHub Actions secrets — either with the GitHub CLI:

```powershell
# Base64-encode the .jks and store it as a secret in one step:
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\my-upload-key.jks")) | gh secret set KEYSTORE_BASE64
gh secret set KEYSTORE_PASSWORD   # type the keystore password from above
gh secret set KEY_PASSWORD        # type it again (same password)
gh secret set KEY_ALIAS --body "upload"
```

…or by hand at
<https://github.com/Oxygen-Low/AI-Social-Media-App/settings/secrets/actions>
→ **New repository secret**, using the clipboard for the long value:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\my-upload-key.jks")) | Set-Clipboard
```

| Secret name | Value |
|---|---|
| `KEYSTORE_BASE64` | Base64 of `my-upload-key.jks` (printed/copied above) |
| `KEYSTORE_PASSWORD` | The keystore password you typed in step 1 |
| `KEY_PASSWORD` | Same password |
| `KEY_ALIAS` | `upload` |

Already have an upload keystore from Android Studio / AI Studio? Skip the
creation step, run the verify step against that file, and set `KEY_ALIAS`
to whatever alias it shows. Do **not** reuse `~/.android/debug.keystore`
(the stock debug key).

### Building a signed release locally

```powershell
$env:KEYSTORE_PATH = "$PWD\my-upload-key.jks"
$env:KEYSTORE_PASSWORD = "<your password>"
$env:KEY_PASSWORD = "<your password>"
$env:KEY_ALIAS = "upload"
.\gradlew.bat assembleRelease
# APK: app\build\outputs\apk\release\app-release.apk
```

## 2. Cut a release

Push to `main` — that's the whole trigger. Every push publishes a new stable
release:

`.github/workflows/release.yml` then:

1. Looks at the latest stable GitHub Release. `versionName` becomes the next
   patch (`1.2.3` → `1.2.4`) or `releaseBaseVersion` from `gradle.properties`,
   whichever is higher. Local builds default to that base version.
   `versionCode` becomes the previous release's `versionCode` + 1, starting at
   `1` when no release exists yet. Both strictly increase, which Android
   requires for in-place updates — never override `versionCode` with a
   lower/equal value than an already-shipped build.
2. Decodes `KEYSTORE_BASE64`, runs `testDebugUnitTest`, builds
   `assembleRelease`, and verifies the APK signature with `apksigner`.
3. Publishes a GitHub Release containing:
   - `AI-Social-Media-1.2.3.apk`
   - `AI-Social-Media-1.2.3.apk.sha256`
   - `update.json` — `{versionName, versionCode, tag, apkName, apkUrl, sha256}`,
     which is exactly what the in-app updater reads.

Releases are always **stable** (never prereleases), so the auto-updater will
offer every published build to users.

To choose the version name explicitly, push a version tag instead:

```bash
git tag v1.2.3
git push origin v1.2.3
```

The tag supplies `versionName`; `versionCode` still auto-increments from the
latest release. You can also run **Actions → Release → Run workflow** manually;
blank inputs use the same automatic versioning as a `main` push, and custom
inputs override it.

Release notes are auto-generated; categorize commits/PRs with `enhancement`,
`feature`, `bug`, or `fix` labels (see `.github/release.yml`), or edit the
notes after publishing.

## 3. How the in-app updater behaves

- On launch (setting: Global Settings → *Check for Updates on Launch*,
  default on) it silently queries
  `GET https://api.github.com/repos/Oxygen-Low/AI-Social-Media-App/releases/latest`
  and offers an update only if `update.json` has a higher `versionCode`
  (falling back to a version-name comparison for releases without
  `update.json`). Tapping **Later** suppresses that version until a newer
  one ships.
- **Global Settings → App Updates → Check for Updates** runs the same check
  manually and reports failures (offline, no releases yet) instead of
  staying silent.
- When an update is offered, the prompt lists the commits shipped since the
  installed version — newest first, at most 8 — grouped under the version
  that introduced them, showing only each commit's subject line and date.
  Several commits pushed together form one version (one group), and a
  version whose tag points at the same commit as its predecessor contributes
  no group. The list is rebuilt at check time from the release tags
  (`GET /releases`, then `GET /compare/<previous tag>...<tag>` per version,
  walking newest-first until 8 commits are found), so it also covers
  releases published before this existed. If that lookup fails the update is
  still offered, just without the commit list.
- **Download** fetches the APK into the app cache, verifies the SHA-256
  from `update.json`, then **Install** opens the system installer
  (via FileProvider). On Android 8+ the user may first be sent to
  *Install unknown apps* settings for AI Social Media — that's Android's own gate,
  and the prompt offers Install again on return.
- Versions before this updater existed can still be updated: just install
  the new signed APK manually once. From then on it self-updates.

## 4. AI providers (in-app keys, not build secrets)

Text generation runs on **BeaverNet** and image generation on **AI Horde**;
users enter their own keys under **Global Settings → API Keys** (stored only
on-device in DataStore — these are *not* GitHub secrets).

- **BeaverNet API key (required)** — every text request tries, in order:
  `iamroot/vllm8000-reasoning/GLM-Steam-320B-A18B-v2` (skipped while its
  upstream queue is busy), `blue/DeepSeek-V4.1-Flash`,
  `Sheer/Artemis-31B-1.2-Q8`, `Cgg507/ornith-1.5-35b-a3b-reap20-v3`.
  A *model-side* rate limit marks that model unavailable for a cooldown and
  moves to the next. A *key-usage* failure (rejected key / usage or quota
  gone) instead **pauses the running generation** and shows a dialog asking
  the user to re-check/reset the key at net.beaverai.org; **Save key &
  continue** resumes the same request, Cancel stops it (already-generated
  content stays saved). Images are only ever sent to the model when
  generating comments on the post that owns them, and only the two
  vision-capable models are tried for those.
- **AI Horde API key (optional)** — blank uses the documented anonymous key
  (`0000000000`) in the lowest-priority queue, so portraits/post photos can
  take minutes; a personal key jumps the queue.

Generation UX: feed pulses and event generation show a two-bar loading card
(posts & comments left, images left). The card disappears as soon as the
text is generated — post images keep generating in the background and their
posts show **Generating… (queue #N)** until the photo lands.
