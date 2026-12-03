# ToriWords for Android

The native Android app (Kotlin, Jetpack Compose, Android 12+). It shares no code with iOS: only the parity fixtures in
`fixtures/` and the dictionary built by `tools/dictionary/`. The specification of the app is in
[docs/](docs/README.md).

## Prerequisites

| Tool | Version | Pinned in |
|---|---|---|
| JDK | 21 or newer (CI uses Temurin 21) | `.github/workflows/ci.yml` (`java-version`) |
| Android SDK | platform 37 (compile and target SDK; min SDK 31) | `app/build.gradle.kts` |
| Gradle | the wrapper; no local install needed | `gradle/wrapper/gradle-wrapper.properties` |
| AGP, Kotlin, libraries | see file | `gradle/libs.versions.toml` |
| uv + Python 3.12 (fixtures, dictionary tools) | — | `tools/*/pyproject.toml` |

Gradle finds the SDK through `ANDROID_HOME` or `sdk.dir` in `android/local.properties` (gitignored). Android Studio
writes that file when it opens the `android/` folder.

## Build and run the app

```sh
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug    # installs on a connected device or emulator (API 31+)
```

Or open `android/` in Android Studio and run the `app` configuration.

A debug build runs without any setup. It uses the committed sample dictionary (see [Dictionary](#dictionary)), and
Google Drive sync stays off until you register an OAuth client for your debug key
(see [Google Drive OAuth setup](#google-drive-oauth-setup)).

## Architecture

Local-first, no backend. Each device keeps the whole vocabulary in a local SQLite database. Optional sync between the
user's Android devices goes through the hidden app data folder of their Google Drive. Android and iOS do not sync with
each other; the JSON backup moves words between them. Everything runs in one app process, so every entry point
shares one database instance. The `app` module is the screens and platform glue; the logic lives in library modules.

```mermaid
flowchart TB
    subgraph Entry["Entry points (one app process)"]
        Main["MainActivity<br/>all screens"]
        Cap["CaptureActivity<br/>PROCESS_TEXT / SEND sheet"]
        Widget["TodayWidget<br/>Glance"]
        Work["WorkManager workers<br/>sync, enrichment, ML Kit model,<br/>reminder, dictionary install"]
        Rcv["AlarmReceiver,<br/>SystemEventsReceiver"]
    end

    subgraph Modules["Gradle modules"]
        App["app<br/>ToriApp, screens, ViewModels"]
        DS[designsystem]
        Sync["sync<br/>SyncEngine"]
        Enr[enrichment]
        Dict[dictionary]
        Store[store]
        Core["core<br/>pure Kotlin"]
    end

    Entry --> App
    App --> Sync & Enr & Dict & DS
    Sync --> Store
    Enr --> Store
    Store --> Core
    Dict --> Core

    App -- "writes" --> Snap[("widget-snapshot.json")]
    Snap -- "reads" --> Widget
    Store --- UserDB[("user.sqlite<br/>Room, bundled SQLite, WAL")]
    Dict --- DictDB[("dictionary.sqlite<br/>read-only, FTS5")]
    Sync <--> Drive[("Google Drive appDataFolder<br/>only when sync is on")]
```

| Module | What it holds |
|---|---|
| `app` | `MainActivity` (single activity, Navigation 3) and `CaptureActivity`, Compose screens with one ViewModel each, the Glance widget, WorkManager workers, alarm and system receivers. `ToriApp` is the composition root (hand-written constructor injection, no DI framework) |
| `core` | Pure Kotlin/JVM, no Android imports: IDs, text and URL keys, HLC, merge, sync wire format, capture rules, FSRS-6 scheduler, daily queue, review session, stats, widget snapshot |
| `dictionary` | Installs `dictionary.sqlite` and reads it (lookup, forms, reverse RU→EN, related words) |
| `store` | `user.sqlite` on Room: records, writes that stamp HLC clocks and outbox rows in one transaction, queries, capture, review commits, maintenance, backup, export and restore, per-device settings (DataStore) |
| `sync` | `SyncEngine` over the Drive appDataFolder: Drive REST v3 on OkHttp, authorization with Play services `AuthorizationClient`, the file format |
| `enrichment` | Enrichment orchestrator (fills words saved without a translation), dictionary lookup and suggestions, ML Kit Translation, text-to-speech |
| `designsystem` | Compose Material 3 theme and tokens, `LogoMark`, `BrandHeader` with its sway model, haptics, shared components |
| `baselineprofile` | Macrobenchmark module that generates the Baseline Profile (cold start to Home) |

More detail: entry points and background work, start-up and restore, concurrency in
[docs/architecture.md](docs/architecture.md). That file is the specification. Where it and the code disagree on module
dependencies, `*/build.gradle.kts` is current.

### Technologies

- **Language and UI:** Kotlin with coroutines and `Flow`, Jetpack Compose with Material 3, Navigation 3, Lifecycle
  ViewModel. No XML layouts, no Fragments.
- **Storage:** Room (KSP) on the bundled SQLite driver; DataStore Preferences for per-device settings.
- **Platform:** WorkManager, inexact `AlarmManager` alarms, Glance (widget), AppCompat (per-app language on API 31–32).
- **Google:** Play services authorization (`drive.appdata` scope only), ML Kit Translation. No analytics, crash or ads
  SDKs.
- **Network and serialization:** OkHttp, kotlinx.serialization.
- **Tests:** JUnit 5 (`core`), JUnit 4 with Robolectric (`store`, `sync`, `app`), Compose UI tests (`app`), the parity
  fixtures shared with iOS.
- **Lint:** Android Lint and ktlint (`intellij_idea` style from `.editorconfig`).
- **CI:** GitHub Actions: lint, debug assemble and JVM unit tests (the `Android (lint, build, unit tests)` job).

## Tests and lint

```sh
cd android
./gradlew :core:test :dictionary:test :store:test :sync:test :enrichment:testDebugUnitTest :app:testDebugUnitTest   # all JVM unit tests, as CI runs them
./gradlew :sync:testDebugUnitTest --tests '*OkHttpDriveApi*'   # one class (`--tests` needs the variant task)
./gradlew lint ktlintCheck                                      # `ktlintFormat` fixes most ktlint findings
```

- All tests run on the JVM; Robolectric stands in for Android in `store`, `sync` and `app`. There are no instrumented
  suites in CI.
- The parity fixtures are read in place from `../fixtures`, never copied.
- Robolectric downloads its android-all jars into a Maven repository under the Gradle user home
  (`robolectric-m2`), not `~/.m2`, so tests also run with a read-only home directory.

The sync scenarios in `fixtures/sync/` run against an in-memory Drive fake. How the iCloud-shaped scenarios map to Drive
is in [docs/testing.md](docs/testing.md#4-sync-scenarios-on-the-drive-fake).

## SQLite driver

`store` uses Room on `BundledSQLiteDriver` (`androidx.sqlite:sqlite-bundled`), not the framework SQLite:

- one SQLite version (3.50, FTS5 enabled) on every API level, matching the behaviour iOS relies on (unsigned BLOB order,
  BINARY collation, FTS5 for the dictionary's reverse lookup);
- the same driver runs in JVM unit tests: tests add `sqlite-bundled-jvm` (native library for the host), otherwise the
  driver fails with `UnsatisfiedLinkError: no sqliteJni`.

`dictionary` reads `dictionary.sqlite` with the same driver (read-only, `immutable=1`).

## Dictionary

The offline EN→RU dictionary is not in git. Both platforms use the same file under `ios/Resources/`:

- **Debug builds and tests** use the committed sample `ios/Resources/dictionary-sample.sqlite`.
- **Release builds** need the full file: run `tools/dictionary/fetch.sh` first, which downloads it to
  `ios/Resources/dictionary.sqlite`. Without it `assembleRelease` fails.

The build packs the file with a `manifest.json` (SHA-256 and size) as a generated asset. On start-up the app installs it
into `noBackupFilesDir/dictionary/` when the SHA-256 differs from the installed one. Building and publishing the
dictionary: [tools/dictionary/README.md](../tools/dictionary/README.md).

## Google Drive OAuth setup

Drive sync uses the `drive.appdata` scope through Play services `AuthorizationClient`; there is no client secret in the
app. Each developer build needs an OAuth client registered for its signing key:

1. In the [Google Cloud console](https://console.cloud.google.com/), create (or pick) a project and enable the
   **Google Drive API**.
2. **OAuth consent screen:** user type External, add the scope `https://www.googleapis.com/auth/drive.appdata`, and add
   your test Google accounts as test users while the app is in testing.
3. **Credentials → Create credentials → OAuth client ID → Android:** package name `com.toriwords.app`, SHA-1 of the debug
   keystore:
   ```sh
   keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android
   ```
   (Release APKs need a second Android client with the release key's SHA-1.)
4. `./gradlew :app:installDebug` on two devices signed in with the same Google account, open Settings → Google Drive
   sync on each and tap **Turn on Google Drive sync**.

Without a matching OAuth client the authorization sheet fails and sync stays off; everything else works.

## Release APK

Push a tag `android-vX.Y.Z`: `.github/workflows/android-release.yml` builds the signed, R8-minified APK and publishes it
as a GitHub Release. versionName is `X.Y.Z`, versionCode `X*10000 + Y*100 + Z`. The signing key comes from the
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_ALIAS` secrets; a local `assembleRelease` needs
the same values in `TORIWORDS_KEYSTORE` (path), `TORIWORDS_KEYSTORE_PASSWORD` and `TORIWORDS_KEY_ALIAS`, and fails
without them.

## Baseline Profile

```sh
./gradlew :app:generateBaselineProfile   # needs a connected device or emulator (API 31+)
```

It writes `app/src/release/generated/baselineProfiles`. CI only assembles the `baselineprofile` test APK; it does not
generate the profile.

## Specs and fixtures

- Android specification: [docs/README.md](docs/README.md). Deliberate differences from iOS:
  [docs/ios-differences.md](docs/ios-differences.md).
- Parity fixtures shared with iOS: `fixtures/`. See `fixtures/README.md`.
- CI: `.github/workflows/ci.yml` (one workflow for every platform; `CI gate` is the required check).
