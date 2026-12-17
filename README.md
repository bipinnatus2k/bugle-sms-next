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
- `:app` — minimal Compose validation UI in four tabs: 场景 (12 human-readable scenario
  cards with step timeline, state diff, run/export/import Repro Pack), 数据 (deterministic
  realistic dataset presets + search + conversations/chat with human-readable status),
  真机验收 (11-item device checklist persisted + report export), 高级 (diagnostics, permissions,
  environment controls, outbox/ledger, self-checks). Manual composition root, platform
  notification sink, and in-app self-checks (13).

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
./gradlew test                      # 210 tests across :core:model, :core:data, :app
./gradlew :app:assembleDebug        # APK at app/build/outputs/apk/debug/app-debug.apk
# TLA+ model checks (uses local tla/tla2tools.jar):
bash formal/outbox/run.sh
bash formal/notification/run.sh
```

The 场景 / 真实感测试数据 tabs run the same deterministic `ScenarioEnvironment`/production
classes as the tests; Repro Pack JSON can be exported/imported through the system file picker
and replayed step-by-step. The 高级 tab retains the snapshot controls (SIM removal/swap,
default-SMS role, secondary user, lock state, radio/network, simulated SMS send/receive
permissions), the real `POST_NOTIFICATIONS` runtime permission prompt + system notification
settings shortcut, transport modes, fake provider sync, process-kill/reboot simulation,
notification dismissal, outbox/ledger inspection, and "Run self checks" (13 deterministic
checks).

Status: validation baseline, trace/formal work, and the 2026-12-17 test-ergonomics layer
(scenarios, datasets, Repro Pack UI, device checklist) are committed on branch
`ticket/arch-validation`; not pushed.
