# Architecture Validation Worktree (`ticket/arch-validation`)

Minimal, deliberately structured validation project for the target architecture described in
`docs/architecture/00-architecture.md`. It keeps only three modules and verifies the
reliability/performance claims that motivated the redesign:

- `:core:model` — pure Kotlin domain model + deterministic policies (send gate, result/MMS
  classification, delivery-report normalization, notification policy, Class 0 state machine,
  inbound charset decoding).
- `:core:data` — Room schema/DAOs, single write path (`MessageStore`), keyset read queries,
  incremental sync, send outbox + receipt ledger, MMS download lane, notification publisher
  with persistent alert ledger, Direct Boot spool + unlock reconciliation, quick reply use case.
- `:app` — minimal Compose validation UI in five tabs: 场景 (12 human-readable scenario
  cards with step timeline, state diff, run/export/import Repro Pack), 操作台 (normal-app
  composer with contacts/SIM/SMS-MMS/delayed send, incoming SMS/MMS/Class 0 simulation,
  platform snapshot controls, transport/MMS modes), 数据 (dataset presets + search +
  conversations/chat with download/resend/delivery-report actions), 验收 (13-item checklist
  tagged real-system vs simulated, persisted + report export), 高级 (diagnostics incl.
  notification debug events/active list, permissions, environment, outbox/ledger, self-checks).
  Manual composition root, Android-conventional MessagingStyle notification sink (one independent notification per conversation, no app-level group summary) with reply/mark-read/dismiss receivers, and in-app self-checks (13).

## Docs
- `docs/architecture/00-architecture.md` — complete target architecture design.
- `docs/architecture/01-validation-plan.md` — validation scope and scenario matrix.
- `docs/architecture/02-validation-report.md` — executed results, coverage map, gaps/risks.
- `docs/architecture/03-observability-and-trace-replay.md` — structured trace journal, logical
  snapshots, replay harness, time-travel diff and fuzz invariants.
- `docs/architecture/04-formal-verification.md` — TLA+/PlusCal models for outbox+receipts and
  notification ledger, TLC results and how to rerun (`formal/`).
- `docs/architecture/05-test-ergonomics-and-real-data.md` — human testability redesign:
  scenario cards, realistic datasets, Repro Pack import/export/replay, device checklist.
  Implemented state and remaining gaps in §8.
- `tla/` — local TLA+ tooling (`tla2tools.jar`, TLAToolbox zip), git-ignored (not committed).

## Build & test
```bash
./gradlew test                      # 218 tests across :core:model, :core:data, :app
./gradlew :app:assembleDebug        # APK at app/build/outputs/apk/debug/app-debug.apk
# TLA+ model checks (uses local tla/tla2tools.jar):
bash formal/outbox/run.sh
bash formal/notification/run.sh
```

The 场景 / 操作台 / 数据 tabs run the same deterministic `ScenarioEnvironment`/production
classes as the tests; Repro Pack JSON can be exported/imported through the system file picker
and replayed step-by-step. The 操作台 tab provides normal-app entry points (contact/number
composer with SIM/SMS-MMS/delayed send, incoming SMS/MMS/Class 0 simulation, MMS download
modes, platform snapshot controls, transport modes, time advance, process-kill/reboot) so every
验收 checklist item is executable; checklist items are tagged 真实系统 vs 模拟触发 and an
explicit not-wired note lists capabilities still backed by snapshots/fakes. The 高级 tab keeps
the raw diagnostics (including notification debug events/active list), permissions, fake
provider sync, outbox/ledger inspection, and "Run self checks" (13 deterministic checks).

Status: validation baseline, trace/formal work, the 2026-12-17 test-ergonomics layer,
the 2026-12-17 testability follow-up (操作台 entries, delayed send, MMS/Class 0 simulation,
MessagingStyle notifications with reply/mark-read/dismiss actions, notification diagnostics,
executable checklist) and the 2026-12-25 device-test fixes (MMS/Class 0 receive delay,
per-conversation notification dismissal, user-locked send gate, explicit airplane-mode toggle,
sticky transport modes) are committed on branch `ticket/arch-validation`; not pushed.
