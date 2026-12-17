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
- `:app` — minimal Compose validation UI (Chats / Chat / Diagnostics) with a manual
  composition root, platform notification sink, and in-app self-checks.

## Docs
- `docs/architecture/00-architecture.md` — complete target architecture design.
- `docs/architecture/01-validation-plan.md` — validation scope and scenario matrix.
- `docs/architecture/02-validation-report.md` — executed results, coverage map, gaps/risks.
- `docs/architecture/03-observability-and-trace-replay.md` — structured trace journal, logical
  snapshots, replay harness, time-travel diff and fuzz invariants.
- `docs/architecture/04-formal-verification.md` — TLA+/PlusCal models for outbox+receipts and
  notification ledger, TLC results and how to rerun (`formal/`).
- `tla/` — local TLA+ tooling (`tla2tools.jar`, TLAToolbox zip), git-ignored (not committed).

## Build & test
```bash
./gradlew test                      # 202 tests across :core:model, :core:data, :app
./gradlew :app:assembleDebug        # APK at app/build/outputs/apk/debug/app-debug.apk
# TLA+ model checks (uses local tla/tla2tools.jar):
bash formal/outbox/run.sh
bash formal/notification/run.sh
```

The diagnostics tab exposes snapshot controls (SIM removal/swap, default-SMS role, secondary
user, lock state, radio/network, simulated SMS send/receive permissions), the real
`POST_NOTIFICATIONS` runtime permission prompt + system notification settings shortcut,
transport modes, fake provider sync, process-kill/reboot simulation, notification dismissal,
outbox/ledger inspection, and "Run self checks" (11 deterministic checks).

Status: uncommitted on branch `ticket/arch-validation`, created from `dev` @ `e41e312f`.
