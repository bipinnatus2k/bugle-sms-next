# Outbox formal model (TLA+ / PlusCal)

This directory models the send-outbox protocol of the architecture-validation
project (`core/model/SendPolicy.kt`, `core/data/queue/*`, `OutboxDao.kt`,
`docs/architecture/00-architecture.md` §4). The file `Outbox.tla` contains the
PlusCal source (inside `(* --fair algorithm Outbox ... *)`) plus the translated
TLA+ (`BEGIN/END TRANSLATION`), so it is the single model file.

## Files

- `Outbox.tla` — PlusCal source + translated TLA+ (do not edit below
  `BEGIN TRANSLATION`; edit the PlusCal block and re-run `pcal.trans`).
- `Outbox.cfg` — TLC constants, `VIEW View`, `SPECIFICATION`, and all invariants.
- `run.sh` — re-translates PlusCal, runs TLC, restores `Outbox.cfg` (pcal.trans
  rewrites it), and cleans the old model backup.
- `README.md` — this file.

## What is modeled

Two message rows (`Msgs = {"m1","m2"}`) plus a single engine process generation
and platform snapshot. Each row follows the real split between attempt identity
and retry budget.

| Model field | Kotlin / SQL mapping |
|---|---|
| `status` `YET` / `SENDING` / `RESENDING` / `AWAITING` / `FAILED` / `COMPLETE` / `DELIVERED` | `MessageState` codes 4 / 5 / 6 / 7 / 8 (and 9 emergency folded into `FAILED`) / 1 / 2 |
| `epoch` | `messages.epoch` (`resetForResend` increments it) |
| `attemptId` | `messages.attempt_id` (`markSending` / `markResending` increment it) |
| `budget` | `messages.budget_used` (incremented only on retryable failure settlement) |
| `owner` | `messages.in_flight_owner`; `-1` is the model sentinel for SQL `NULL`/none (TLC rejects mixing strings and ints in one field) |
| `boot` | `messages.in_flight_boot` / `boot_id` |
| `due` | abstraction of `next_attempt_at <= now` (set FALSE by Dispatch, TRUE by TimerTick) |
| `windowOpen` | abstraction of `now - retry_start_timestamp < resendWindowMs` (per row) |
| `routeSim` | `messages.route_sim_id` route snapshot; fixed to `simA` in this run; `simMatches = FALSE` represents a present SIM whose identity changed (e.g. `simB` with a recycled `subId`) |
| `curProcess`, `boot` | current `processOwner` generation and `bootId`; crash/reboot increments them |
| `simPresent`, `simMatches`, `roleDefault`, `permSend`, `radioOn` | `PlatformSnapshot` / `SendGate` prerequisites (`activeSims`, `simId`, `UserRole.PRIMARY`, `isDefaultSmsApp`, permissions, `RadioState`) |
| `GateReady` | conjunction of the five prerequisite flags; only used in the Dispatch guard |
| histories | `prevEpoch`, `prevAttempt`, `prevAttemptEpoch`, `prevBudget`, `prevBudgetEpoch`, `settledEpoch`, `settledAttempt`, `deliveredAtEpoch`, `healBudget`, `dispatchGateOk`, `dispatchDueOk`, `lastAction` |

### Actions and Kotlin mapping

| PlusCal branch (logical action) | Kotlin / architecture mapping |
|---|---|
| `Dispatch(m)` | `SendQueueEngine.drain` → `SendGate.evaluate == Ready` → `dispatch`; conditional `OutboxDao.markSending` / `markResending` (statuses 4→5, 7→6), increments `attempt_id`, records owner/boot, clears due. Budget unchanged. |
| `Expire(m)` | `SendGate` `Expire` (`WINDOW_EXPIRED` / `MMS_EXPIRED`) + `OutboxDao.markFailed` on `YET`/`AWAITING`; terminal `FAILED`. |
| `SettleReceipt(m, e, a, ok)` (matching key) | `SendReceiptProcessor.settleIfComplete` + `SendSettler.settleSuccess` / `settleFailure`. `ok=TRUE` → `COMPLETE`, owner cleared. `ok=FALSE` → retryable failure: budget+1 when left `AWAITING` (status 7, due FALSE); if `budget+1 > MaxRetries` or window closed → `FAILED` (status 8) with **no budget increment**, matching `markFailed`, which does not set `budget_used`. |
| `StaleReceipt(m, e, a, ok)` (mismatching key) | Late/duplicate/old-epoch receipt rejected by the `row.status IN (5,6) AND epoch = ? AND attempt_id = ?` check in `settleIfComplete`; action body has no assignment to `row` (only `lastAction := "StaleReceipt"`). |
| `Timeout(m)` | `withTimeout(config.sendTimeoutMs)` path in `dispatch` calling `settler.settleFailure(..., SmsResultPolicy.timeout(), ...)`; same retryable failure handling as failed receipt. Owner must still be the current process. |
| `Crash` | Process death: new `processOwner` generation; in-flight rows keep old owner/boot. |
| `Reboot` | Boot epoch + new process generation; in-flight rows keep old owner/boot. |
| `Heal(m)` | `SendQueueEngine.reconcile`: in-flight row whose `owner`/`boot` no longer matches current process → `OutboxDao.markInterrupted` (status 7 `AWAITING`, `INTERRUPTED`, owner/boot cleared, `budget_used` unchanged). Model sets `due = FALSE`; real `nextAttemptAt = max(now, lastAttemptAt + receiptGraceMs)`. |
| `TimerTick` | Abstract time passing / backoff / receipt grace: sets `due = TRUE` for all rows. |
| `Resend(m)` | User manual resend from `FAILED` with `epoch < MaxEpoch`: `OutboxDao.resetForResend` (status 8→4 `YET`, `epoch+1`, `attempt_id=0`, `budget_used=0`, `retry_start_timestamp=now`, `next_attempt_at=now`, owner/boot cleared). Model also reopens `windowOpen[m]` to mirror the fresh `retry_start_timestamp`. |
| `EnvironmentChange` | Nondeterministic changes to `simPresent` / `simMatches` / `roleDefault` / `permSend` / `radioOn` (one flag toggles per step; any combination reachable). |
| `CloseWindow` | Retry window expiry for all rows (`windowOpen = FALSE`). |
| `DeliveryReport(m, ok)` | `DeliveryReportProcessor.process`: `COMPLETE` → `DELIVERED` (`markDelivered`) or `FAILED` (`markDeliveryFailed`, budget unchanged), and `DELIVERED` absorbs any late report as a no-op. |

## Invariants (all checked by TLC, all hold)

| Invariant | Meaning |
|---|---|
| `TypeOK` | All variables are in their declared finite domains (including `owner = -1` sentinel, `lastAction` set, history functions). |
| `BudgetBound` | `∀m: row[m].budget <= MaxRetries`. Terminal failure keeps the budget at its previous value, matching `markFailed`. |
| `BudgetZeroAfterResend` | Any row in `YET` has `budget = 0` and `attemptId = 0` (initial state and after `Resend`). |
| `NoDispatchWithoutGate` | Rows in `SENDING`/`RESENDING` only exist after a dispatch whose guard saw `GateReady` and `due` (`dispatchGateOk`, `dispatchDueOk`). |
| `InFlightOwned` | `SENDING`/`RESENDING` rows always have an owner (`owner /= -1`). |
| `EpochMonotonic` | `prevEpoch[m] <= row[m].epoch` for all rows. |
| `AttemptMonotonicWithinEpoch` | If `epoch` is unchanged from the previous observation, `attemptId` is nondecreasing; on an epoch change `attemptId = 0`. |
| `BudgetMonotonicWithinEpoch` | If `epoch` is unchanged, `budget` is nondecreasing; on an epoch change `budget = 0`. |
| `InterruptedDoesNotConsumeBudget` | If `lastAction[m] = "Heal"`, the row is `AWAITING`, owner `-1`, `due = FALSE`, and `budget = healBudget[m]` (the budget recorded in the Heal transition, i.e. unchanged). |
| `NoDoubleSettlement` | Terminal rows have `settledEpoch = epoch` and `settledAttempt = attemptId`; pending rows have `settledEpoch < epoch`. A terminal settlement in one epoch cannot be reached twice without a `Resend` incrementing the epoch. |
| `DeliveredNoDowngrade` | Once a row was delivered at epoch `e` (`deliveredAtEpoch >= 0`), while the row remains in epoch `e` its status must stay `DELIVERED`; no failure report or other action can downgrade it. |
| `StaleReceiptIgnored` | A state whose last row action was `StaleReceipt` is still in-flight and owned; structurally the `StaleReceipt` branch has no assignment to `row`, so every stale step satisfies `row' = row`. |

## Exact commands

From the worktree root (`D:\Project\kotlin\worktrees\messaging-arch-validation`):

```bash
./formal/outbox/run.sh
```

`run.sh` performs (with `Outbox.cfg` backed up around `pcal.trans` because
`pcal.trans` prepends a comment / writes a default cfg):

```bash
java -cp tla/tla2tools.jar pcal.trans formal/outbox/Outbox.tla
cd formal/outbox
rm -rf states
java -XX:+UseParallelGC -cp ../../tla/tla2tools.jar tlc2.TLC \
  -workers "${TLC_WORKERS:-1}" -config Outbox.cfg -metadir states -cleanup Outbox.tla
```

Notes on Windows/Git Bash:

- TLC rejects `formal/outbox/Outbox.tla` from the repo root with
  `File name 'formal/outbox/Outbox' does not match ... 'Outbox'`.
  Running TLC from `formal/outbox` with `Outbox.tla` works; `run.sh` does this.
- `pcal.trans` is idempotent on the already translated file (it refreshes the
  translation from the embedded PlusCal source).
- `run.sh` defaults to single worker (`TLC_WORKERS=1`) because TLC
  2026.12.16's `-workers auto` occasionally fails on this Windows host with a
  missing disk-state pool file (`StatePoolReader ...`). Single worker measured
  ~90s for the checked config; `TLC_WORKERS=auto` gave ~27–31s when it worked.

## TLC result (final green run)

Constants in `Outbox.cfg`:

```tla
Msgs = {"m1", "m2"}
MaxRetries = 1
MaxEpoch = 1
MaxProcesses = 1
MaxBoots = 1
```

Command output summary (TLC2 Version 2026.12.16.022133; counts identical for
single-worker and `-workers auto`):

```
Model checking completed. No error has been found.
  Estimates of the probability that TLC did not check all reachable states
  because two distinct states had the same fingerprint:
  calculated (optimistic):  val = 2.4E-7
  based on the actual fingerprints:  val = 9.5E-9
11929222 states generated, 379939 distinct states found, 0 states left on queue.
The depth of the complete state graph search is 32.
The average outdegree of the complete state graph is 1 (minimum is 0, the maximum 11 and the 95th percentile is 4).
Finished in 27s at (2026-12-17 04:14:25)   # -workers auto; single worker ~90s
```

A smaller variant for a very quick check is `MaxBoots = 0` with the same other
constants (Reboot disabled, Crash/Heal still exercised): **94,607 distinct
states** in about 8 seconds. Keep `MaxBoots = 1` and `MaxProcesses = 1` to
exercise both Crash and Reboot/Heal; that is the checked configuration above.

### Scaling

The state space is roughly the product of the two row states times the
environment/process states and history variants. To explore more retries,
resends or process generations, raise one constant at a time, e.g.:

- `MaxEpoch = 2` (two user resends) — expect a moderate increase;
- `MaxRetries = 2` (up to three dispatch attempts per epoch) — larger;
- `MaxProcesses = 2` or `MaxBoots = 2` — larger due to more owner/boot pairs;
- 3 messages (`Msgs = {"m1","m2","m3"}`) will multiply the row state space;
  reduce bounds (e.g. `MaxEpoch = 0` or `MaxBoots = 0`, or run one message) if
  using 3+ messages in an exhaustive check.

## Model limitations / abstractions

1. **Failure classification is coarse.** All failed receipts (`ok=FALSE`) and
   timeouts are treated as retryable, budget-consuming failures. The model does
   not distinguish `WAIT_RADIO`/`WAIT_NETWORK` (which consume no budget),
   `TERMINAL` reasons (`NULL_PDU`, emergency number, etc.), `FailureReason`
   codes, MMS protocol/expiry/HTTP/fallback rules, or multi-part receipt
   aggregation (`parts_total = 1` in the model). `Expire` models window expiry
   only.
2. **Gate/expiry precedence differs from Kotlin.** In `SendGate.evaluate`,
   role/permission waits are checked before window expiry; `drain` checks
   `nextAttemptAt` before evaluating the gate. The model's `Expire` is enabled
   whenever `windowOpen` is false and the row is `YET`/`AWAITING`, and does not
   require `due` or `GateReady` (this follows the requested action shape). It
   is therefore slightly more permissive about when expiry is observed.
3. **Time is boolean.** There is no clock: `due` and `windowOpen` are the only
   time abstractions. Backoff delays (`5s, 10s, ...`), `receiptGraceMs`, hard
   timeout duration, MMS expiry, and the difference between backoff and grace
   are not timed. `CloseWindow` closes all rows' windows at once; `Resend`
   reopens the row's window to model `retry_start_timestamp = now` in
   `resetForResend`.
4. **Bounds are small on purpose.** `MaxRetries=1`, `MaxEpoch=1`,
   `MaxProcesses=1`, `MaxBoots=1` keep the exhaustive search under one million
   states. Process ids are `0..MaxProcesses+MaxBoots` (reboot also allocates a
   new generation); `owner = -1` is the null sentinel. `AttemptMax` is
   `MaxRetries + MaxProcesses + MaxBoots + 1`; longer runs need this bound
   increased as well.
5. **Environment bits are quotiented for TLC fingerprinting (`VIEW View`).**
   The five prerequisite booleans are modeled and toggled individually, but
   `View` maps a state to `GateReady = roleDefault /\ permSend /\ simPresent
   /\ simMatches /\ radioOn` (plus every other state variable). This is a
   bisimulation quotient because the flags are only read through that
   conjunction and the toggle actions can reach both truth values from any
   combination. Reported distinct states are therefore quotient states, not
   all `2^5` raw environment combinations. `TypeOK` still checks every flag is
   boolean.
6. **History compression.** `lastAction` has four values (`None`, `Other`,
   `Heal`, `StaleReceipt`) instead of one per action; all non-Heal/Stale
   actions write `Other` and global/tick/close actions normalize histories to
   current row values. `DeliveredNoDowngrade` uses `deliveredAtEpoch` instead of
   a full `prevStatus` variable. `StaleReceiptIgnored` checks the observable
   history (`lastAction = "StaleReceipt"`) plus in-flight/owner safety; the
   no-mutation property itself is by construction because that branch assigns
   only `lastAction`, never `row` (recording a full previous row would multiply
   the state space).
7. **SIM identity is simplified.** Both messages start with `routeSim =
   "simA"`; `simB` identity reuse is represented by `simMatches = FALSE`
   while `simPresent = TRUE`. Multiple simultaneous SIMs / per-route
   `route_sub_id` differences are not modeled.
8. **Delivery-report implementation observation (resolved in validation code).**
   The model follows the requested guard: delivery reports are considered only
   from `COMPLETE` (or as no-ops from `DELIVERED`). The model surfaced that the
   original validation Kotlin implementation's `OutboxDao.markDelivered`
   updated by `id` with no status guard and `markDeliveryFailed` guarded only
   `status <> 2`, so a late/duplicate delivery report from an older send could
   move a newer `YET/AWAITING/SENDING/RESENDING` row to `DELIVERED`/`FAILED`.
   Fixed in the validation implementation:
   - `DeliveryReportProcessor` now applies COMPLETE reports only to
     `COMPLETE`/`FAILED` rows and failure reports only to `COMPLETE` rows
     (guarding `YET/AWAITING/SENDING/RESENDING` and no double-fail);
   - `OutboxDao.markDelivered` guards `status IN (1,8)`,
     `markDeliveryFailed` guards `status = 1`;
   - regression test `LateDeliveryReportGuardTest` (5 tests) locks this.
   Production hardening still recommended: carry `epoch`/`attempt_id` in the
   DELIVERED PendingIntent extras and correlate in the processor (URI alone
   cannot distinguish attempts if a URI is reused across resend).
9. **Liveness is not checked.** `--fair` translates to `WF_vars(Next)` on the
   single algorithm action; it does not provide per-branch weak fairness for
   the `either` alternatives, and no `PROPERTY` section is included. All
   safety invariants above are checked exhaustively; liveness/progress could be
   added later with explicit action-level fairness assumptions.
10. **`Expire` and terminal failure budget behavior.** As in Kotlin
    `markFailed`, a terminal failure does not increment `budgetUsed`; the
    budget increases only when a retryable failure leaves the row `AWAITING`.
    This is what keeps `BudgetBound` invariant even when `budget + 1 >
    MaxRetries`.
