---- MODULE Outbox ----
EXTENDS Integers, TLC

CONSTANTS Msgs, MaxRetries, MaxEpoch, MaxProcesses, MaxBoots

Statuses == {"YET", "SENDING", "RESENDING", "AWAITING", "FAILED", "COMPLETE", "DELIVERED"}
SimIds == {"simA", "simB"}
ActionNames == {"None", "Other", "Heal", "StaleReceipt"}

ProcessIds == 0..(MaxProcesses + MaxBoots)
Owners == -1..(MaxProcesses + MaxBoots)
Epochs == 0..MaxEpoch
AttemptMax == MaxRetries + MaxProcesses + MaxBoots + 1
Attempts == 0..AttemptMax

Row == [status : Statuses,
        epoch : Epochs,
        attemptId : Attempts,
        budget : 0..MaxRetries,
        owner : Owners,
        boot : 0..MaxBoots,
        due : BOOLEAN,
        windowOpen : BOOLEAN,
        routeSim : SimIds]

(* --fair algorithm Outbox
variables
  row = [m \in Msgs |->
           [status |-> "YET", epoch |-> 0, attemptId |-> 0, budget |-> 0,
            owner |-> -1, boot |-> 0, due |-> TRUE, windowOpen |-> TRUE,
            routeSim |-> "simA"]],
  curProcess = 0,
  boot = 0,
  simPresent = TRUE,
  simMatches = TRUE,
  roleDefault = TRUE,
  permSend = TRUE,
  radioOn = TRUE,
  dispatchGateOk = [m \in Msgs |-> FALSE],
  dispatchDueOk = [m \in Msgs |-> FALSE],
  prevEpoch = [m \in Msgs |-> 0],
  prevAttempt = [m \in Msgs |-> 0],
  prevAttemptEpoch = [m \in Msgs |-> 0],
  prevBudget = [m \in Msgs |-> 0],
  prevBudgetEpoch = [m \in Msgs |-> 0],
  settledEpoch = [m \in Msgs |-> -1],
  settledAttempt = [m \in Msgs |-> 0],
  deliveredAtEpoch = [m \in Msgs |-> -1],
  healBudget = [m \in Msgs |-> 0],
  lastAction = [m \in Msgs |-> "None"];

define
  IsYetOrAwaiting(s) == s \in {"YET", "AWAITING"}
  IsInFlight(s) == s \in {"SENDING", "RESENDING"}
  IsTerminal(s) == s \in {"COMPLETE", "FAILED", "DELIVERED"}
  IsPending(s) == s \in {"YET", "SENDING", "RESENDING", "AWAITING"}
  AnyWindowOpen == \E mm \in Msgs : row[mm].windowOpen
  GateReady == roleDefault /\ permSend /\ simPresent /\ simMatches /\ radioOn

  (* Environment bits matter only through GateReady (bisimulation quotient);
     VIEW merges environment states with the same GateReady. *)
  View == << row, curProcess, boot, GateReady,
            dispatchGateOk, dispatchDueOk,
            prevEpoch, prevAttempt, prevAttemptEpoch,
            prevBudget, prevBudgetEpoch,
            settledEpoch, settledAttempt, deliveredAtEpoch,
            healBudget, lastAction >>

  TypeOK ==
    /\ curProcess \in ProcessIds
    /\ boot \in 0..MaxBoots
    /\ simPresent \in BOOLEAN /\ simMatches \in BOOLEAN
    /\ roleDefault \in BOOLEAN /\ permSend \in BOOLEAN /\ radioOn \in BOOLEAN
    /\ row \in [Msgs -> Row]
    /\ dispatchGateOk \in [Msgs -> BOOLEAN]
    /\ dispatchDueOk \in [Msgs -> BOOLEAN]
    /\ prevEpoch \in [Msgs -> Epochs]
    /\ prevAttempt \in [Msgs -> Attempts]
    /\ prevAttemptEpoch \in [Msgs -> Epochs]
    /\ prevBudget \in [Msgs -> 0..MaxRetries]
    /\ prevBudgetEpoch \in [Msgs -> Epochs]
    /\ settledEpoch \in [Msgs -> -1..MaxEpoch]
    /\ settledAttempt \in [Msgs -> Attempts]
    /\ deliveredAtEpoch \in [Msgs -> -1..MaxEpoch]
    /\ healBudget \in [Msgs -> 0..MaxRetries]
    /\ lastAction \in [Msgs -> ActionNames]

  BudgetBound ==
    \A mm \in Msgs : row[mm].budget <= MaxRetries

  BudgetZeroAfterResend ==
    \A mm \in Msgs :
      row[mm].status = "YET" => row[mm].budget = 0 /\ row[mm].attemptId = 0

  NoDispatchWithoutGate ==
    \A mm \in Msgs :
      IsInFlight(row[mm].status) => dispatchGateOk[mm] /\ dispatchDueOk[mm]

  InFlightOwned ==
    \A mm \in Msgs :
      IsInFlight(row[mm].status) => row[mm].owner /= -1

  EpochMonotonic ==
    \A mm \in Msgs : prevEpoch[mm] <= row[mm].epoch

  AttemptMonotonicWithinEpoch ==
    \A mm \in Msgs :
      /\ (row[mm].epoch = prevAttemptEpoch[mm] => row[mm].attemptId >= prevAttempt[mm])
      /\ (row[mm].epoch /= prevAttemptEpoch[mm] => row[mm].attemptId = 0)

  BudgetMonotonicWithinEpoch ==
    \A mm \in Msgs :
      /\ (row[mm].epoch = prevBudgetEpoch[mm] => row[mm].budget >= prevBudget[mm])
      /\ (row[mm].epoch /= prevBudgetEpoch[mm] => row[mm].budget = 0)

  InterruptedDoesNotConsumeBudget ==
    \A mm \in Msgs :
      lastAction[mm] = "Heal" =>
        (row[mm].status = "AWAITING"
         /\ row[mm].budget = healBudget[mm]
         /\ row[mm].owner = -1
         /\ row[mm].due = FALSE)

  NoDoubleSettlement ==
    \A mm \in Msgs :
      /\ (IsTerminal(row[mm].status) =>
            settledEpoch[mm] = row[mm].epoch
            /\ settledAttempt[mm] = row[mm].attemptId)
      /\ (IsPending(row[mm].status) =>
            settledEpoch[mm] < row[mm].epoch)

  DeliveredNoDowngrade ==
    \A mm \in Msgs :
      (deliveredAtEpoch[mm] >= 0 /\ row[mm].epoch = deliveredAtEpoch[mm])
        => row[mm].status = "DELIVERED"

  StaleReceiptIgnored ==
    \A mm \in Msgs :
      lastAction[mm] = "StaleReceipt" =>
        (IsInFlight(row[mm].status) /\ row[mm].owner /= -1)
end define

begin
  Loop:
  while TRUE do
    either
      (* Dispatch(m) *)
      with m \in { mm \in Msgs :
            IsYetOrAwaiting(row[mm].status)
            /\ row[mm].due
            /\ row[mm].windowOpen
            /\ GateReady } do
        prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
        prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
        prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
        prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
        prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
        healBudget := [healBudget EXCEPT ![m] = 0];
        settledAttempt := [settledAttempt EXCEPT ![m] = 0];
        dispatchGateOk := [dispatchGateOk EXCEPT ![m] = TRUE];
        dispatchDueOk := [dispatchDueOk EXCEPT ![m] = TRUE];
        row := [row EXCEPT ![m] =
          [status |-> IF row[m].status = "YET" THEN "SENDING" ELSE "RESENDING",
           epoch |-> row[m].epoch,
           attemptId |-> row[m].attemptId + 1,
           budget |-> row[m].budget,
           owner |-> curProcess,
           boot |-> boot,
           due |-> FALSE,
           windowOpen |-> row[m].windowOpen,
           routeSim |-> row[m].routeSim]];
        lastAction := [lastAction EXCEPT ![m] = "Other"];
      end with;

    or
      (* Expire(m) *)
      with m \in { mm \in Msgs :
            IsYetOrAwaiting(row[mm].status) /\ ~row[mm].windowOpen } do
        prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
        prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
        prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
        prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
        prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
        healBudget := [healBudget EXCEPT ![m] = 0];
        settledEpoch := [settledEpoch EXCEPT ![m] = row[m].epoch];
        settledAttempt := [settledAttempt EXCEPT ![m] = row[m].attemptId];
        row := [row EXCEPT ![m] =
          [status |-> "FAILED",
           epoch |-> row[m].epoch,
           attemptId |-> row[m].attemptId,
           budget |-> row[m].budget,
           owner |-> -1,
           boot |-> 0,
           due |-> row[m].due,
           windowOpen |-> row[m].windowOpen,
           routeSim |-> row[m].routeSim]];
        lastAction := [lastAction EXCEPT ![m] = "Other"];
      end with;

    or
      (* SettleReceipt(m, epoch, attemptId, ok) with matching key *)
      with m \in { mm \in Msgs : IsInFlight(row[mm].status) } do
        with ok \in BOOLEAN do
          prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
          prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
          prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
          prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
          prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
          healBudget := [healBudget EXCEPT ![m] = 0];
          if ok then
            settledEpoch := [settledEpoch EXCEPT ![m] = row[m].epoch];
            settledAttempt := [settledAttempt EXCEPT ![m] = row[m].attemptId];
            row := [row EXCEPT ![m] =
              [status |-> "COMPLETE",
               epoch |-> row[m].epoch,
               attemptId |-> row[m].attemptId,
               budget |-> row[m].budget,
               owner |-> -1,
               boot |-> 0,
               due |-> row[m].due,
               windowOpen |-> row[m].windowOpen,
               routeSim |-> row[m].routeSim]];
          else
            if row[m].budget + 1 > MaxRetries \/ ~row[m].windowOpen then
              settledEpoch := [settledEpoch EXCEPT ![m] = row[m].epoch];
              settledAttempt := [settledAttempt EXCEPT ![m] = row[m].attemptId];
              row := [row EXCEPT ![m] =
                [status |-> "FAILED",
                 epoch |-> row[m].epoch,
                 attemptId |-> row[m].attemptId,
                 budget |-> row[m].budget,
                 owner |-> -1,
                 boot |-> 0,
                 due |-> row[m].due,
                 windowOpen |-> row[m].windowOpen,
                 routeSim |-> row[m].routeSim]];
            else
              settledAttempt := [settledAttempt EXCEPT ![m] = 0];
              row := [row EXCEPT ![m] =
                [status |-> "AWAITING",
                 epoch |-> row[m].epoch,
                 attemptId |-> row[m].attemptId,
                 budget |-> row[m].budget + 1,
                 owner |-> -1,
                 boot |-> 0,
                 due |-> FALSE,
                 windowOpen |-> row[m].windowOpen,
                 routeSim |-> row[m].routeSim]];
            end if;
          end if;
          lastAction := [lastAction EXCEPT ![m] = "Other"];
        end with;
      end with;

    or
      (* StaleReceipt(m, e, a, ok): mismatching key cannot mutate row *)
      with m \in { mm \in Msgs : IsInFlight(row[mm].status) } do
        with e \in Epochs do
          with a \in Attempts do
            with ok \in BOOLEAN do
              await e /= row[m].epoch \/ a /= row[m].attemptId;
              prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
              prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
              prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
              prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
              prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
              healBudget := [healBudget EXCEPT ![m] = 0];
              lastAction := [lastAction EXCEPT ![m] = "StaleReceipt"];
            end with;
          end with;
        end with;
      end with;

    or
      (* Timeout(m) *)
      with m \in { mm \in Msgs :
            IsInFlight(row[mm].status) /\ row[mm].owner = curProcess } do
        prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
        prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
        prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
        prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
        prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
        healBudget := [healBudget EXCEPT ![m] = 0];
        if row[m].budget + 1 > MaxRetries \/ ~row[m].windowOpen then
          settledEpoch := [settledEpoch EXCEPT ![m] = row[m].epoch];
          settledAttempt := [settledAttempt EXCEPT ![m] = row[m].attemptId];
          row := [row EXCEPT ![m] =
            [status |-> "FAILED",
             epoch |-> row[m].epoch,
             attemptId |-> row[m].attemptId,
             budget |-> row[m].budget,
             owner |-> -1,
             boot |-> 0,
             due |-> row[m].due,
             windowOpen |-> row[m].windowOpen,
             routeSim |-> row[m].routeSim]];
        else
          settledAttempt := [settledAttempt EXCEPT ![m] = 0];
          row := [row EXCEPT ![m] =
            [status |-> "AWAITING",
             epoch |-> row[m].epoch,
             attemptId |-> row[m].attemptId,
             budget |-> row[m].budget + 1,
             owner |-> -1,
             boot |-> 0,
             due |-> FALSE,
             windowOpen |-> row[m].windowOpen,
             routeSim |-> row[m].routeSim]];
        end if;
        lastAction := [lastAction EXCEPT ![m] = "Other"];
      end with;

    or
      (* Crash *)
      await curProcess < MaxProcesses;
      curProcess := curProcess + 1;
      prevEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevAttempt := [mm \in Msgs |-> row[mm].attemptId];
      prevAttemptEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevBudget := [mm \in Msgs |-> row[mm].budget];
      prevBudgetEpoch := [mm \in Msgs |-> row[mm].epoch];
      healBudget := [mm \in Msgs |-> 0];
      lastAction := [mm \in Msgs |-> "Other"];

    or
      (* Reboot *)
      await boot < MaxBoots /\ curProcess < MaxProcesses + MaxBoots;
      boot := boot + 1;
      curProcess := curProcess + 1;
      prevEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevAttempt := [mm \in Msgs |-> row[mm].attemptId];
      prevAttemptEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevBudget := [mm \in Msgs |-> row[mm].budget];
      prevBudgetEpoch := [mm \in Msgs |-> row[mm].epoch];
      healBudget := [mm \in Msgs |-> 0];
      lastAction := [mm \in Msgs |-> "Other"];

    or
      (* Heal(m) *)
      with m \in { mm \in Msgs :
            IsInFlight(row[mm].status)
            /\ (row[mm].owner /= curProcess \/ row[mm].boot /= boot) } do
        prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
        prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
        prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
        prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
        prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
        healBudget := [healBudget EXCEPT ![m] = row[m].budget];
        settledAttempt := [settledAttempt EXCEPT ![m] = 0];
        row := [row EXCEPT ![m] =
          [status |-> "AWAITING",
           epoch |-> row[m].epoch,
           attemptId |-> row[m].attemptId,
           budget |-> row[m].budget,
           owner |-> -1,
           boot |-> 0,
           due |-> FALSE,
           windowOpen |-> row[m].windowOpen,
           routeSim |-> row[m].routeSim]];
        lastAction := [lastAction EXCEPT ![m] = "Heal"];
      end with;

    or
      (* TimerTick: abstract time passing / backoff expiry *)
      await \E mm \in Msgs : ~row[mm].due;
      prevEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevAttempt := [mm \in Msgs |-> row[mm].attemptId];
      prevAttemptEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevBudget := [mm \in Msgs |-> row[mm].budget];
      prevBudgetEpoch := [mm \in Msgs |-> row[mm].epoch];
      healBudget := [mm \in Msgs |-> 0];
      settledAttempt := [mm \in Msgs |->
        IF IsTerminal(row[mm].status) THEN row[mm].attemptId ELSE 0];
      lastAction := [mm \in Msgs |-> "Other"];
      row := [mm \in Msgs |-> [row[mm] EXCEPT !.due = TRUE]];

    or
      (* Resend(m): user resend from FAILED *)
      with m \in { mm \in Msgs :
            row[mm].status = "FAILED" /\ row[mm].epoch < MaxEpoch } do
        prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
        prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
        prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
        prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
        prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
        healBudget := [healBudget EXCEPT ![m] = 0];
        settledAttempt := [settledAttempt EXCEPT ![m] = 0];
        row := [row EXCEPT ![m] =
          [status |-> "YET",
           epoch |-> row[m].epoch + 1,
           attemptId |-> 0,
           budget |-> 0,
           owner |-> -1,
           boot |-> 0,
           due |-> TRUE,
           windowOpen |-> TRUE,
           routeSim |-> row[m].routeSim]];
        lastAction := [lastAction EXCEPT ![m] = "Other"];
      end with;

    or
      (* EnvironmentChange: toggle one prerequisite flag *)
      either
        simPresent := ~simPresent;
      or
        simMatches := ~simMatches;
      or
        roleDefault := ~roleDefault;
      or
        permSend := ~permSend;
      or
        radioOn := ~radioOn;
      end either;
      prevEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevAttempt := [mm \in Msgs |-> row[mm].attemptId];
      prevAttemptEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevBudget := [mm \in Msgs |-> row[mm].budget];
      prevBudgetEpoch := [mm \in Msgs |-> row[mm].epoch];
      healBudget := [mm \in Msgs |-> 0];
      lastAction := [mm \in Msgs |-> "Other"];

    or
      (* CloseWindow: retry window expires for all rows *)
      await AnyWindowOpen;
      prevEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevAttempt := [mm \in Msgs |-> row[mm].attemptId];
      prevAttemptEpoch := [mm \in Msgs |-> row[mm].epoch];
      prevBudget := [mm \in Msgs |-> row[mm].budget];
      prevBudgetEpoch := [mm \in Msgs |-> row[mm].epoch];
      healBudget := [mm \in Msgs |-> 0];
      lastAction := [mm \in Msgs |-> "Other"];
      row := [mm \in Msgs |-> [row[mm] EXCEPT !.windowOpen = FALSE]];

    or
      (* DeliveryReport(m, ok) *)
      with m \in { mm \in Msgs :
            row[mm].status = "COMPLETE" \/ row[mm].status = "DELIVERED" } do
        with ok \in BOOLEAN do
          if row[m].status = "COMPLETE" then
            prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
            prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
            prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
            prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
            prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
            healBudget := [healBudget EXCEPT ![m] = 0];
            if ok then
              deliveredAtEpoch := [deliveredAtEpoch EXCEPT ![m] = row[m].epoch];
              row := [row EXCEPT ![m] =
                [status |-> "DELIVERED",
                 epoch |-> row[m].epoch,
                 attemptId |-> row[m].attemptId,
                 budget |-> row[m].budget,
                 owner |-> row[m].owner,
                 boot |-> row[m].boot,
                 due |-> row[m].due,
                 windowOpen |-> row[m].windowOpen,
                 routeSim |-> row[m].routeSim]];
            else
              row := [row EXCEPT ![m] =
                [status |-> "FAILED",
                 epoch |-> row[m].epoch,
                 attemptId |-> row[m].attemptId,
                 budget |-> row[m].budget,
                 owner |-> -1,
                 boot |-> 0,
                 due |-> row[m].due,
                 windowOpen |-> row[m].windowOpen,
                 routeSim |-> row[m].routeSim]];
            end if;
            lastAction := [lastAction EXCEPT ![m] = "Other"];
          else
            (* DELIVERED: late/duplicate delivery report is a no-op on the row *)
            prevEpoch := [prevEpoch EXCEPT ![m] = row[m].epoch];
            prevAttempt := [prevAttempt EXCEPT ![m] = row[m].attemptId];
            prevAttemptEpoch := [prevAttemptEpoch EXCEPT ![m] = row[m].epoch];
            prevBudget := [prevBudget EXCEPT ![m] = row[m].budget];
            prevBudgetEpoch := [prevBudgetEpoch EXCEPT ![m] = row[m].epoch];
            healBudget := [healBudget EXCEPT ![m] = 0];
            lastAction := [lastAction EXCEPT ![m] = "Other"];
          end if;
        end with;
      end with;
    end either;
  end while;
end algorithm; *)
\* BEGIN TRANSLATION (chksum(pcal) = "7c28162a" /\ chksum(tla) = "fa34db03")
VARIABLES row, curProcess, boot, simPresent, simMatches, roleDefault, 
          permSend, radioOn, dispatchGateOk, dispatchDueOk, prevEpoch, 
          prevAttempt, prevAttemptEpoch, prevBudget, prevBudgetEpoch, 
          settledEpoch, settledAttempt, deliveredAtEpoch, healBudget, 
          lastAction

(* define statement *)
IsYetOrAwaiting(s) == s \in {"YET", "AWAITING"}
IsInFlight(s) == s \in {"SENDING", "RESENDING"}
IsTerminal(s) == s \in {"COMPLETE", "FAILED", "DELIVERED"}
IsPending(s) == s \in {"YET", "SENDING", "RESENDING", "AWAITING"}
AnyWindowOpen == \E mm \in Msgs : row[mm].windowOpen
GateReady == roleDefault /\ permSend /\ simPresent /\ simMatches /\ radioOn



View == << row, curProcess, boot, GateReady,
          dispatchGateOk, dispatchDueOk,
          prevEpoch, prevAttempt, prevAttemptEpoch,
          prevBudget, prevBudgetEpoch,
          settledEpoch, settledAttempt, deliveredAtEpoch,
          healBudget, lastAction >>

TypeOK ==
  /\ curProcess \in ProcessIds
  /\ boot \in 0..MaxBoots
  /\ simPresent \in BOOLEAN /\ simMatches \in BOOLEAN
  /\ roleDefault \in BOOLEAN /\ permSend \in BOOLEAN /\ radioOn \in BOOLEAN
  /\ row \in [Msgs -> Row]
  /\ dispatchGateOk \in [Msgs -> BOOLEAN]
  /\ dispatchDueOk \in [Msgs -> BOOLEAN]
  /\ prevEpoch \in [Msgs -> Epochs]
  /\ prevAttempt \in [Msgs -> Attempts]
  /\ prevAttemptEpoch \in [Msgs -> Epochs]
  /\ prevBudget \in [Msgs -> 0..MaxRetries]
  /\ prevBudgetEpoch \in [Msgs -> Epochs]
  /\ settledEpoch \in [Msgs -> -1..MaxEpoch]
  /\ settledAttempt \in [Msgs -> Attempts]
  /\ deliveredAtEpoch \in [Msgs -> -1..MaxEpoch]
  /\ healBudget \in [Msgs -> 0..MaxRetries]
  /\ lastAction \in [Msgs -> ActionNames]

BudgetBound ==
  \A mm \in Msgs : row[mm].budget <= MaxRetries

BudgetZeroAfterResend ==
  \A mm \in Msgs :
    row[mm].status = "YET" => row[mm].budget = 0 /\ row[mm].attemptId = 0

NoDispatchWithoutGate ==
  \A mm \in Msgs :
    IsInFlight(row[mm].status) => dispatchGateOk[mm] /\ dispatchDueOk[mm]

InFlightOwned ==
  \A mm \in Msgs :
    IsInFlight(row[mm].status) => row[mm].owner /= -1

EpochMonotonic ==
  \A mm \in Msgs : prevEpoch[mm] <= row[mm].epoch

AttemptMonotonicWithinEpoch ==
  \A mm \in Msgs :
    /\ (row[mm].epoch = prevAttemptEpoch[mm] => row[mm].attemptId >= prevAttempt[mm])
    /\ (row[mm].epoch /= prevAttemptEpoch[mm] => row[mm].attemptId = 0)

BudgetMonotonicWithinEpoch ==
  \A mm \in Msgs :
    /\ (row[mm].epoch = prevBudgetEpoch[mm] => row[mm].budget >= prevBudget[mm])
    /\ (row[mm].epoch /= prevBudgetEpoch[mm] => row[mm].budget = 0)

InterruptedDoesNotConsumeBudget ==
  \A mm \in Msgs :
    lastAction[mm] = "Heal" =>
      (row[mm].status = "AWAITING"
       /\ row[mm].budget = healBudget[mm]
       /\ row[mm].owner = -1
       /\ row[mm].due = FALSE)

NoDoubleSettlement ==
  \A mm \in Msgs :
    /\ (IsTerminal(row[mm].status) =>
          settledEpoch[mm] = row[mm].epoch
          /\ settledAttempt[mm] = row[mm].attemptId)
    /\ (IsPending(row[mm].status) =>
          settledEpoch[mm] < row[mm].epoch)

DeliveredNoDowngrade ==
  \A mm \in Msgs :
    (deliveredAtEpoch[mm] >= 0 /\ row[mm].epoch = deliveredAtEpoch[mm])
      => row[mm].status = "DELIVERED"

StaleReceiptIgnored ==
  \A mm \in Msgs :
    lastAction[mm] = "StaleReceipt" =>
      (IsInFlight(row[mm].status) /\ row[mm].owner /= -1)


vars == << row, curProcess, boot, simPresent, simMatches, roleDefault, 
           permSend, radioOn, dispatchGateOk, dispatchDueOk, prevEpoch, 
           prevAttempt, prevAttemptEpoch, prevBudget, prevBudgetEpoch, 
           settledEpoch, settledAttempt, deliveredAtEpoch, healBudget, 
           lastAction >>

Init == (* Global variables *)
        /\ row = [m \in Msgs |->
                    [status |-> "YET", epoch |-> 0, attemptId |-> 0, budget |-> 0,
                     owner |-> -1, boot |-> 0, due |-> TRUE, windowOpen |-> TRUE,
                     routeSim |-> "simA"]]
        /\ curProcess = 0
        /\ boot = 0
        /\ simPresent = TRUE
        /\ simMatches = TRUE
        /\ roleDefault = TRUE
        /\ permSend = TRUE
        /\ radioOn = TRUE
        /\ dispatchGateOk = [m \in Msgs |-> FALSE]
        /\ dispatchDueOk = [m \in Msgs |-> FALSE]
        /\ prevEpoch = [m \in Msgs |-> 0]
        /\ prevAttempt = [m \in Msgs |-> 0]
        /\ prevAttemptEpoch = [m \in Msgs |-> 0]
        /\ prevBudget = [m \in Msgs |-> 0]
        /\ prevBudgetEpoch = [m \in Msgs |-> 0]
        /\ settledEpoch = [m \in Msgs |-> -1]
        /\ settledAttempt = [m \in Msgs |-> 0]
        /\ deliveredAtEpoch = [m \in Msgs |-> -1]
        /\ healBudget = [m \in Msgs |-> 0]
        /\ lastAction = [m \in Msgs |-> "None"]

Next == \/ /\ \E m \in      { mm \in Msgs :
                       IsYetOrAwaiting(row[mm].status)
                       /\ row[mm].due
                       /\ row[mm].windowOpen
                       /\ GateReady }:
                /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                /\ settledAttempt' = [settledAttempt EXCEPT ![m] = 0]
                /\ dispatchGateOk' = [dispatchGateOk EXCEPT ![m] = TRUE]
                /\ dispatchDueOk' = [dispatchDueOk EXCEPT ![m] = TRUE]
                /\ row' =      [row EXCEPT ![m] =
                          [status |-> IF row[m].status = "YET" THEN "SENDING" ELSE "RESENDING",
                           epoch |-> row[m].epoch,
                           attemptId |-> row[m].attemptId + 1,
                           budget |-> row[m].budget,
                           owner |-> curProcess,
                           boot |-> boot,
                           due |-> FALSE,
                           windowOpen |-> row[m].windowOpen,
                           routeSim |-> row[m].routeSim]]
                /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, settledEpoch, deliveredAtEpoch>>
        \/ /\ \E m \in      { mm \in Msgs :
                       IsYetOrAwaiting(row[mm].status) /\ ~row[mm].windowOpen }:
                /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                /\ settledEpoch' = [settledEpoch EXCEPT ![m] = row[m].epoch]
                /\ settledAttempt' = [settledAttempt EXCEPT ![m] = row[m].attemptId]
                /\ row' =      [row EXCEPT ![m] =
                          [status |-> "FAILED",
                           epoch |-> row[m].epoch,
                           attemptId |-> row[m].attemptId,
                           budget |-> row[m].budget,
                           owner |-> -1,
                           boot |-> 0,
                           due |-> row[m].due,
                           windowOpen |-> row[m].windowOpen,
                           routeSim |-> row[m].routeSim]]
                /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, deliveredAtEpoch>>
        \/ /\ \E m \in { mm \in Msgs : IsInFlight(row[mm].status) }:
                \E ok \in BOOLEAN:
                  /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                  /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                  /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                  /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                  /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                  /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                  /\ IF ok
                        THEN /\ settledEpoch' = [settledEpoch EXCEPT ![m] = row[m].epoch]
                             /\ settledAttempt' = [settledAttempt EXCEPT ![m] = row[m].attemptId]
                             /\ row' =      [row EXCEPT ![m] =
                                       [status |-> "COMPLETE",
                                        epoch |-> row[m].epoch,
                                        attemptId |-> row[m].attemptId,
                                        budget |-> row[m].budget,
                                        owner |-> -1,
                                        boot |-> 0,
                                        due |-> row[m].due,
                                        windowOpen |-> row[m].windowOpen,
                                        routeSim |-> row[m].routeSim]]
                        ELSE /\ IF row[m].budget + 1 > MaxRetries \/ ~row[m].windowOpen
                                   THEN /\ settledEpoch' = [settledEpoch EXCEPT ![m] = row[m].epoch]
                                        /\ settledAttempt' = [settledAttempt EXCEPT ![m] = row[m].attemptId]
                                        /\ row' =      [row EXCEPT ![m] =
                                                  [status |-> "FAILED",
                                                   epoch |-> row[m].epoch,
                                                   attemptId |-> row[m].attemptId,
                                                   budget |-> row[m].budget,
                                                   owner |-> -1,
                                                   boot |-> 0,
                                                   due |-> row[m].due,
                                                   windowOpen |-> row[m].windowOpen,
                                                   routeSim |-> row[m].routeSim]]
                                   ELSE /\ settledAttempt' = [settledAttempt EXCEPT ![m] = 0]
                                        /\ row' =      [row EXCEPT ![m] =
                                                  [status |-> "AWAITING",
                                                   epoch |-> row[m].epoch,
                                                   attemptId |-> row[m].attemptId,
                                                   budget |-> row[m].budget + 1,
                                                   owner |-> -1,
                                                   boot |-> 0,
                                                   due |-> FALSE,
                                                   windowOpen |-> row[m].windowOpen,
                                                   routeSim |-> row[m].routeSim]]
                                        /\ UNCHANGED settledEpoch
                  /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, deliveredAtEpoch>>
        \/ /\ \E m \in { mm \in Msgs : IsInFlight(row[mm].status) }:
                \E e \in Epochs:
                  \E a \in Attempts:
                    \E ok \in BOOLEAN:
                      /\ e /= row[m].epoch \/ a /= row[m].attemptId
                      /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                      /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                      /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                      /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                      /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                      /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                      /\ lastAction' = [lastAction EXCEPT ![m] = "StaleReceipt"]
           /\ UNCHANGED <<row, curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt, deliveredAtEpoch>>
        \/ /\ \E m \in      { mm \in Msgs :
                       IsInFlight(row[mm].status) /\ row[mm].owner = curProcess }:
                /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                /\ IF row[m].budget + 1 > MaxRetries \/ ~row[m].windowOpen
                      THEN /\ settledEpoch' = [settledEpoch EXCEPT ![m] = row[m].epoch]
                           /\ settledAttempt' = [settledAttempt EXCEPT ![m] = row[m].attemptId]
                           /\ row' =      [row EXCEPT ![m] =
                                     [status |-> "FAILED",
                                      epoch |-> row[m].epoch,
                                      attemptId |-> row[m].attemptId,
                                      budget |-> row[m].budget,
                                      owner |-> -1,
                                      boot |-> 0,
                                      due |-> row[m].due,
                                      windowOpen |-> row[m].windowOpen,
                                      routeSim |-> row[m].routeSim]]
                      ELSE /\ settledAttempt' = [settledAttempt EXCEPT ![m] = 0]
                           /\ row' =      [row EXCEPT ![m] =
                                     [status |-> "AWAITING",
                                      epoch |-> row[m].epoch,
                                      attemptId |-> row[m].attemptId,
                                      budget |-> row[m].budget + 1,
                                      owner |-> -1,
                                      boot |-> 0,
                                      due |-> FALSE,
                                      windowOpen |-> row[m].windowOpen,
                                      routeSim |-> row[m].routeSim]]
                           /\ UNCHANGED settledEpoch
                /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, deliveredAtEpoch>>
        \/ /\ curProcess < MaxProcesses
           /\ curProcess' = curProcess + 1
           /\ prevEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevAttempt' = [mm \in Msgs |-> row[mm].attemptId]
           /\ prevAttemptEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevBudget' = [mm \in Msgs |-> row[mm].budget]
           /\ prevBudgetEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ healBudget' = [mm \in Msgs |-> 0]
           /\ lastAction' = [mm \in Msgs |-> "Other"]
           /\ UNCHANGED <<row, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt, deliveredAtEpoch>>
        \/ /\ boot < MaxBoots /\ curProcess < MaxProcesses + MaxBoots
           /\ boot' = boot + 1
           /\ curProcess' = curProcess + 1
           /\ prevEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevAttempt' = [mm \in Msgs |-> row[mm].attemptId]
           /\ prevAttemptEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevBudget' = [mm \in Msgs |-> row[mm].budget]
           /\ prevBudgetEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ healBudget' = [mm \in Msgs |-> 0]
           /\ lastAction' = [mm \in Msgs |-> "Other"]
           /\ UNCHANGED <<row, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt, deliveredAtEpoch>>
        \/ /\ \E m \in      { mm \in Msgs :
                       IsInFlight(row[mm].status)
                       /\ (row[mm].owner /= curProcess \/ row[mm].boot /= boot) }:
                /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                /\ healBudget' = [healBudget EXCEPT ![m] = row[m].budget]
                /\ settledAttempt' = [settledAttempt EXCEPT ![m] = 0]
                /\ row' =      [row EXCEPT ![m] =
                          [status |-> "AWAITING",
                           epoch |-> row[m].epoch,
                           attemptId |-> row[m].attemptId,
                           budget |-> row[m].budget,
                           owner |-> -1,
                           boot |-> 0,
                           due |-> FALSE,
                           windowOpen |-> row[m].windowOpen,
                           routeSim |-> row[m].routeSim]]
                /\ lastAction' = [lastAction EXCEPT ![m] = "Heal"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, deliveredAtEpoch>>
        \/ /\ \E mm \in Msgs : ~row[mm].due
           /\ prevEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevAttempt' = [mm \in Msgs |-> row[mm].attemptId]
           /\ prevAttemptEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevBudget' = [mm \in Msgs |-> row[mm].budget]
           /\ prevBudgetEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ healBudget' = [mm \in Msgs |-> 0]
           /\ settledAttempt' =                 [mm \in Msgs |->
                                IF IsTerminal(row[mm].status) THEN row[mm].attemptId ELSE 0]
           /\ lastAction' = [mm \in Msgs |-> "Other"]
           /\ row' = [mm \in Msgs |-> [row[mm] EXCEPT !.due = TRUE]]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, deliveredAtEpoch>>
        \/ /\ \E m \in      { mm \in Msgs :
                       row[mm].status = "FAILED" /\ row[mm].epoch < MaxEpoch }:
                /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                /\ settledAttempt' = [settledAttempt EXCEPT ![m] = 0]
                /\ row' =      [row EXCEPT ![m] =
                          [status |-> "YET",
                           epoch |-> row[m].epoch + 1,
                           attemptId |-> 0,
                           budget |-> 0,
                           owner |-> -1,
                           boot |-> 0,
                           due |-> TRUE,
                           windowOpen |-> TRUE,
                           routeSim |-> row[m].routeSim]]
                /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, deliveredAtEpoch>>
        \/ /\ \/ /\ simPresent' = ~simPresent
                 /\ UNCHANGED <<simMatches, roleDefault, permSend, radioOn>>
              \/ /\ simMatches' = ~simMatches
                 /\ UNCHANGED <<simPresent, roleDefault, permSend, radioOn>>
              \/ /\ roleDefault' = ~roleDefault
                 /\ UNCHANGED <<simPresent, simMatches, permSend, radioOn>>
              \/ /\ permSend' = ~permSend
                 /\ UNCHANGED <<simPresent, simMatches, roleDefault, radioOn>>
              \/ /\ radioOn' = ~radioOn
                 /\ UNCHANGED <<simPresent, simMatches, roleDefault, permSend>>
           /\ prevEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevAttempt' = [mm \in Msgs |-> row[mm].attemptId]
           /\ prevAttemptEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevBudget' = [mm \in Msgs |-> row[mm].budget]
           /\ prevBudgetEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ healBudget' = [mm \in Msgs |-> 0]
           /\ lastAction' = [mm \in Msgs |-> "Other"]
           /\ UNCHANGED <<row, curProcess, boot, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt, deliveredAtEpoch>>
        \/ /\ AnyWindowOpen
           /\ prevEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevAttempt' = [mm \in Msgs |-> row[mm].attemptId]
           /\ prevAttemptEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ prevBudget' = [mm \in Msgs |-> row[mm].budget]
           /\ prevBudgetEpoch' = [mm \in Msgs |-> row[mm].epoch]
           /\ healBudget' = [mm \in Msgs |-> 0]
           /\ lastAction' = [mm \in Msgs |-> "Other"]
           /\ row' = [mm \in Msgs |-> [row[mm] EXCEPT !.windowOpen = FALSE]]
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt, deliveredAtEpoch>>
        \/ /\ \E m \in      { mm \in Msgs :
                       row[mm].status = "COMPLETE" \/ row[mm].status = "DELIVERED" }:
                \E ok \in BOOLEAN:
                  IF row[m].status = "COMPLETE"
                     THEN /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                          /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                          /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                          /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                          /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                          /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                          /\ IF ok
                                THEN /\ deliveredAtEpoch' = [deliveredAtEpoch EXCEPT ![m] = row[m].epoch]
                                     /\ row' =      [row EXCEPT ![m] =
                                               [status |-> "DELIVERED",
                                                epoch |-> row[m].epoch,
                                                attemptId |-> row[m].attemptId,
                                                budget |-> row[m].budget,
                                                owner |-> row[m].owner,
                                                boot |-> row[m].boot,
                                                due |-> row[m].due,
                                                windowOpen |-> row[m].windowOpen,
                                                routeSim |-> row[m].routeSim]]
                                ELSE /\ row' =      [row EXCEPT ![m] =
                                               [status |-> "FAILED",
                                                epoch |-> row[m].epoch,
                                                attemptId |-> row[m].attemptId,
                                                budget |-> row[m].budget,
                                                owner |-> -1,
                                                boot |-> 0,
                                                due |-> row[m].due,
                                                windowOpen |-> row[m].windowOpen,
                                                routeSim |-> row[m].routeSim]]
                                     /\ UNCHANGED deliveredAtEpoch
                          /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
                     ELSE /\ prevEpoch' = [prevEpoch EXCEPT ![m] = row[m].epoch]
                          /\ prevAttempt' = [prevAttempt EXCEPT ![m] = row[m].attemptId]
                          /\ prevAttemptEpoch' = [prevAttemptEpoch EXCEPT ![m] = row[m].epoch]
                          /\ prevBudget' = [prevBudget EXCEPT ![m] = row[m].budget]
                          /\ prevBudgetEpoch' = [prevBudgetEpoch EXCEPT ![m] = row[m].epoch]
                          /\ healBudget' = [healBudget EXCEPT ![m] = 0]
                          /\ lastAction' = [lastAction EXCEPT ![m] = "Other"]
                          /\ UNCHANGED << row, deliveredAtEpoch >>
           /\ UNCHANGED <<curProcess, boot, simPresent, simMatches, roleDefault, permSend, radioOn, dispatchGateOk, dispatchDueOk, settledEpoch, settledAttempt>>

Spec == /\ Init /\ [][Next]_vars
        /\ WF_vars(Next)

\* END TRANSLATION 
====
