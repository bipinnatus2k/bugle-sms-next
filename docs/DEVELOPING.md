# Developer Guide

**English** | [简体中文](DEVELOPING.zh-CN.md)

Technical notes for building and contributing to BuglesNext. For what the app
does, see the [README](../README.md).

## Toolchain

Version numbers are pinned in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml)
and the convention plugins; treat them as a tested set and don't bump them
casually.

| | |
|---|---|
| Kotlin / Compose | 2.4.20 / BOM 2026.09.00, Material 3 |
| Build | Gradle 9.7.1 · AGP 9.4.1 · JDK 17+ (21 recommended; Paparazzi needs 21) |
| SDK | `compileSdk` 37 · `minSdk` 26 · `targetSdk` 37 |
| DI / storage / navigation | Hilt 2.60.1 · Room 2.8.5 · Navigation 3 1.2.0 |
| Package | `dev.bipinnatus.messaging` (namespace `com.android.messaging`) |

Create an untracked `local.properties` with your SDK path (or export
`ANDROID_HOME`):

```properties
sdk.dir=D:/Android/sdk
```

## Build & run

```bash
# Debug APK → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# Build and install on a connected device
./gradlew :app:installDebug
```

The debug build is signed with the standard debug keystore and is the intended
build for real-device testing. The release build has no signing config yet
(`isMinifyEnabled = false`), so it is not directly installable.

## Project layout

```
:app                  Application shell: manifest, DI aggregation, legacy AOSP tree,
                      activity/service/receiver entry points, slot wiring
:core:domain          Pure-Kotlin domain models and repository interfaces
:core:data            Room implementation of the repositories; owns the database
:core:designsystem    Compose theme, typography, colours and dp/corner tokens
:core:chatui          Clean-room chat primitives: avatar, bubble, list row, swipe, composer
:core:chiptextfield   Chip-based recipient input (vendored)
:core:mms-protocol    MMS PDU facade, transports, carrier configuration
:core:mmslib          Legacy MMS protocol (Java, being phased out)
:core:analysis        On-device SMS analysis rule engine
:feature:conversationlist   Conversation list screen (Navigation 3 destination)
:feature:conversation       Conversation screen + attachment-panel slot interface
:feature:settings           Settings hub, general and per-subscription screens
:feature:contactpicker      New-conversation recipient picker
:feature:photoviewer        Full-screen photo viewer
:feature:mediapicker        Attachment panel: gallery / camera / audio / document
:feature:search             Message search (keyword × subscription)
:feature:spambox            Quarantine for intercepted messages
:feature:widgets            Glance home-screen widgets
```

### Architecture rules

- **Features depend only on `:core:*`.** Cross-feature UI is joined by slot
  interfaces declared in the consuming feature and implemented in `:app`.
- **One database owner.** Room opens the legacy `bugle_db` and hands the raw
  connection to the remaining legacy code; the system Telephony Provider stays
  the interoperability source of truth. See
  [`docs/adr/0003-dual-store-source-of-truth.md`](adr/0003-dual-store-source-of-truth.md).
- **Strangler-fig migration.** Legacy sources still live at the repo root
  (`src/`, `res/`, `assets/`) and compile into `:app`; each is deleted once its
  replacement ships. See [`docs/adr/0001-strangler-fig-migration.md`](adr/0001-strangler-fig-migration.md).

## Tests & quality gates

```bash
./gradlew test          # all Robolectric unit tests
./gradlew :app:test     # one module (e.g. :feature:conversation:test)
./gradlew lint          # Android lint (non-blocking on the legacy tree)
./gradlew detekt        # detekt + ktlint wrapper + Compose rules
```

- Unit tests run on **Robolectric** with Compose's `createComposeRule`; there are
  no instrumented tests at the moment.
- **detekt** is wired into `check` with per-module baselines, so only new
  findings fail the build. `./gradlew detekt --auto-correct` rewrites files —
  review the diff.
- **Screenshot tests** run on three engines side by side on the pilot modules
  (`:core:chatui`, `:feature:conversationlist`) and are deliberately **not**
  part of `check`:

```bash
# Roborazzi (Robolectric native graphics; the interaction-capable track)
./gradlew :core:chatui:recordRoborazziDebug
./gradlew :core:chatui:verifyRoborazziDebug

# Official Compose Preview Screenshot Testing (test-suites path)
./gradlew :core:chatui:updateScreenshotTestDefaultDebugTestSuite
./gradlew :core:chatui:testScreenshotTestDefaultDebugTestSuite

# Paparazzi (layoutlib)
./gradlew :core:chatui:recordPaparazziDebug
./gradlew :core:chatui:verifyPaparazziDebug
```

### Local setup notes

- Robolectric's JVM arguments are pinned to one machine's layout in the two
  convention plugins (`build-logic/convention/src/main/kotlin/`):
  `java.io.tmpdir`, `user.home` and `robolectric.dependency.dir` all point at
  `D:/Android/gradle-home/…`. Repoint them (or create those directories) for
  your machine; otherwise the test tasks fail before the first assertion.
- On Windows, Gradle daemons hold file locks: `./gradlew --stop` before a clean
  build or full test run. Keep the checkout path short — Robolectric temp paths
  can hit the Windows `MAX_PATH` limit.

## Documentation map

| Path | What's inside |
|---|---|
| [`CONTEXT.md`](../CONTEXT.md) | Domain vocabulary — the naming source of truth |
| [`AGENTS.md`](../AGENTS.md) | Module map, build conventions, and a long list of hard-won toolchain gotchas — useful to humans too |
| [`docs/adr/`](adr/) | Architecture Decision Records |
| [`docs/spec/README.md`](spec/README.md) | Chat UI port spec index and measured Compose/Robolectric facts |
| [`docs/tickets/`](tickets/) | Per-workstream tickets and [`remaining-roadmap.md`](tickets/remaining-roadmap.md) |
| [`docs/tickets/u9-sms-analysis-pipeline.md`](tickets/u9-sms-analysis-pipeline.md), [`u10-custom-rules.md`](tickets/u10-custom-rules.md), [`u11-ml-feedback.md`](tickets/u11-ml-feedback.md) | How the SMS analysis, custom rules and feedback model work |

## Status

The migration is active, not finished: nine Compose feature modules are in
place and covered by roughly 120 test classes, while the remaining legacy
Kotlin sources under `src/` (plus the Java MMS library) are still compiled into
`:app` and are being dismantled ticket by ticket. The app runs on real devices
during development; R8 shrinking and the final schema cleanup are gated on a
stability period. See [`docs/tickets/remaining-roadmap.md`](tickets/remaining-roadmap.md).
