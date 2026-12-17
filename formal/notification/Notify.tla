------------------------------ MODULE Notify ------------------------------
(*
  Formal model of the notification publisher + persistent alert ledger
  protocol (architecture docs/architecture/00-architecture.md section 7,
  NotificationPolicy.kt, NotificationPublisher.kt, NotificationSink.kt,
  NotificationDao.kt).

  PlusCal source; translated TLA+ below is produced by pcal.trans.
*)
EXTENDS Naturals, TLC

CONSTANTS Msgs, Conversations, MaxCrashes

(* --algorithm Notify
variables
  \* Per-message persistent state (M = Msgs).
  arrived         = [m \in Msgs |-> FALSE],
  read            = [m \in Msgs |-> FALSE],
  seen            = [m \in Msgs |-> FALSE],
  suppressed      = [m \in Msgs |-> FALSE],
  intercepted     = [m \in Msgs |-> FALSE],
  alerted         = [m \in Msgs |-> FALSE],   \* ledger alerted_at != null
  dismissed       = [m \in Msgs |-> FALSE],   \* ledger dismissed_at != null
  pendingPost     = [m \in Msgs |-> FALSE],   \* write-ahead committed, post not executed
  alertPosts      = [m \in Msgs |-> 0],       \* alert posts actually executed
  \* Per-conversation shade presence (C = Conversations).
  inShade         = [c \in Conversations |-> FALSE],
  \* Process/global state.
  processActive   = TRUE,
  crashes         = 0,
  sinkEnabled     = TRUE,
  \* History variables for state invariants.
  seenWhenAlerted       = [m \in Msgs |-> FALSE],
  suppressedWhenAlerted = [m \in Msgs |-> FALSE],
  eligibleAtAlert       = [m \in Msgs |-> FALSE],
  prevDismissed   = [m \in Msgs |-> FALSE],
  prevAlerted     = [m \in Msgs |-> FALSE],
  prevRead        = [m \in Msgs |-> FALSE],
  lastAction      = "Init",
  lastArg         = "none";

define
  convOf(m) == IF m = "m3" THEN "C2" ELSE "C1"

  visible(c) ==
    \E m \in Msgs :
      convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m] /\ ~intercepted[m]

  eligible(m) ==
    arrived[m] /\ ~read[m] /\ ~dismissed[m] /\ ~intercepted[m]
      /\ ~seen[m] /\ ~suppressed[m] /\ ~alerted[m]

  alertable(c) ==
    \E m \in Msgs : convOf(m) = c /\ eligible(m)

  hasPending(c) ==
    \E m \in Msgs : convOf(m) = c /\ pendingPost[m]

  dismissAffected(c) ==
    { m \in Msgs : convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m] }
end define;

begin
  Main:
  while TRUE do
    either
      \* 1. External arrival of a new incoming message.
      with m \in { x \in Msgs : ~arrived[x] } do
        arrived := [arrived EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 2. User marks a message read (does not touch alerted/seen).
      with m \in { x \in Msgs : arrived[x] /\ ~read[x] } do
        read := [read EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 3. UI has seen a message (does not touch read).
      with m \in { x \in Msgs : arrived[x] /\ ~seen[x] } do
        seen := [seen EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 4. User swipes the conversation notification: record dismissal
      \*    watermark for every arrived unread non-dismissed message in c.
      \*    Must NOT set read.
      with c \in { x \in Conversations : dismissAffected(x) # {} } do
        prevRead := read;
        prevDismissed := [m \in Msgs |->
          prevDismissed[m] \/ (convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m])];
        dismissed := [m \in Msgs |->
          IF convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m]
          THEN TRUE ELSE dismissed[m]];
        lastAction := "Dismiss";
        lastArg := "none";
      end with;
    or
      \* 5a. Environment suppresses alerts for a message (sync import / policy).
      with m \in { x \in Msgs : ~suppressed[x] } do
        suppressed := [suppressed EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 5b. Environment intercepts a message (spam / rule).
      with m \in { x \in Msgs : ~intercepted[x] } do
        intercepted := [intercepted EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 6a. Publisher reconcile: conversation has no visible message and
      \*     presence/pending work exists -> cancel shade presence.
      with c \in { x \in Conversations :
                    sinkEnabled /\ processActive
                      /\ ~visible(x) /\ (inShade[x] \/ hasPending(x)) } do
        inShade := [inShade EXCEPT ![c] = FALSE];
        lastAction := "ReconcileCancel";
        lastArg := c;
        prevRead := read;
      end with;
    or
      \* 6b. Publisher reconcile: conversation is visible but nothing is
      \*     alertable (already alerted / seen / suppressed / pending) ->
      \*     rebuild presence silently (at-least-once presence).
      with c \in { x \in Conversations :
                    sinkEnabled /\ processActive
                      /\ visible(x) /\ ~alertable(x) } do
        inShade := [inShade EXCEPT ![c] = TRUE];
        lastAction := "ReconcileSilentPost";
        lastArg := c;
        prevRead := read;
      end with;
    or
      \* 6c. Publisher reconcile: write-ahead alert ledger commit.
      with m \in { x \in Msgs :
                    sinkEnabled /\ processActive
                      /\ eligible(x) /\ ~pendingPost[x]
                      /\ visible(convOf(x)) /\ alertable(convOf(x)) } do
        prevAlerted := [alerted EXCEPT ![m] = TRUE];
        seenWhenAlerted := [seenWhenAlerted EXCEPT ![m] = seen[m]];
        suppressedWhenAlerted :=
          [suppressedWhenAlerted EXCEPT ![m] = suppressed[m]];
        eligibleAtAlert := [eligibleAtAlert EXCEPT ![m] = eligible(m)];
        alerted := [alerted EXCEPT ![m] = TRUE];
        pendingPost := [pendingPost EXCEPT ![m] = TRUE];
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    or
      \* 6d. Alert post executed after a committed write-ahead.
      with m \in { x \in Msgs :
                    pendingPost[x] /\ processActive /\ sinkEnabled } do
        pendingPost := [pendingPost EXCEPT ![m] = FALSE];
        inShade := [inShade EXCEPT ![convOf(m)] = TRUE];
        alertPosts := [alertPosts EXCEPT ![m] = alertPosts[m] + 1];
        lastAction := "PostAlert";
        lastArg := m;
        prevRead := read;
      end with;
    or
      \* 7a. Process crash (bounded). Pending post remains pending; shade
      \*     notification is held by the system.
      when processActive /\ crashes < MaxCrashes;
      processActive := FALSE;
      crashes := crashes + 1;
      lastAction := "Other";
      lastArg := "none";
      prevRead := read;
    or
      \* 7b. Process restart.
      when ~processActive;
      processActive := TRUE;
      lastAction := "Other";
      lastArg := "none";
      prevRead := read;
    or
      \* 8. Environment toggles notification capability (permission/channel).
      with b \in { x \in BOOLEAN : x # sinkEnabled } do
        sinkEnabled := b;
        lastAction := "Other";
        lastArg := "none";
        prevRead := read;
      end with;
    end either;
  end while;
end algorithm; *)

\* BEGIN TRANSLATION
VARIABLES arrived, read, seen, suppressed, intercepted, alerted, dismissed, 
          pendingPost, alertPosts, inShade, processActive, crashes, 
          sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, 
          eligibleAtAlert, prevDismissed, prevAlerted, prevRead, lastAction, 
          lastArg

(* define statement *)
convOf(m) == IF m = "m3" THEN "C2" ELSE "C1"

visible(c) ==
  \E m \in Msgs :
    convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m] /\ ~intercepted[m]

eligible(m) ==
  arrived[m] /\ ~read[m] /\ ~dismissed[m] /\ ~intercepted[m]
    /\ ~seen[m] /\ ~suppressed[m] /\ ~alerted[m]

alertable(c) ==
  \E m \in Msgs : convOf(m) = c /\ eligible(m)

hasPending(c) ==
  \E m \in Msgs : convOf(m) = c /\ pendingPost[m]

dismissAffected(c) ==
  { m \in Msgs : convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m] }


vars == << arrived, read, seen, suppressed, intercepted, alerted, dismissed, 
           pendingPost, alertPosts, inShade, processActive, crashes, 
           sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, 
           eligibleAtAlert, prevDismissed, prevAlerted, prevRead, lastAction, 
           lastArg >>

Init == (* Global variables *)
        /\ arrived = [m \in Msgs |-> FALSE]
        /\ read = [m \in Msgs |-> FALSE]
        /\ seen = [m \in Msgs |-> FALSE]
        /\ suppressed = [m \in Msgs |-> FALSE]
        /\ intercepted = [m \in Msgs |-> FALSE]
        /\ alerted = [m \in Msgs |-> FALSE]
        /\ dismissed = [m \in Msgs |-> FALSE]
        /\ pendingPost = [m \in Msgs |-> FALSE]
        /\ alertPosts = [m \in Msgs |-> 0]
        /\ inShade = [c \in Conversations |-> FALSE]
        /\ processActive = TRUE
        /\ crashes = 0
        /\ sinkEnabled = TRUE
        /\ seenWhenAlerted = [m \in Msgs |-> FALSE]
        /\ suppressedWhenAlerted = [m \in Msgs |-> FALSE]
        /\ eligibleAtAlert = [m \in Msgs |-> FALSE]
        /\ prevDismissed = [m \in Msgs |-> FALSE]
        /\ prevAlerted = [m \in Msgs |-> FALSE]
        /\ prevRead = [m \in Msgs |-> FALSE]
        /\ lastAction = "Init"
        /\ lastArg = "none"

Next == \/ /\ \E m \in { x \in Msgs : ~arrived[x] }:
                /\ arrived' = [arrived EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E m \in { x \in Msgs : arrived[x] /\ ~read[x] }:
                /\ read' = [read EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read'
           /\ UNCHANGED <<arrived, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E m \in { x \in Msgs : arrived[x] /\ ~seen[x] }:
                /\ seen' = [seen EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E c \in { x \in Conversations : dismissAffected(x) # {} }:
                /\ prevRead' = read
                /\ prevDismissed' =                [m \in Msgs |->
                                    prevDismissed[m] \/ (convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m])]
                /\ dismissed' =            [m \in Msgs |->
                                IF convOf(m) = c /\ arrived[m] /\ ~read[m] /\ ~dismissed[m]
                                THEN TRUE ELSE dismissed[m]]
                /\ lastAction' = "Dismiss"
                /\ lastArg' = "none"
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevAlerted>>
        \/ /\ \E m \in { x \in Msgs : ~suppressed[x] }:
                /\ suppressed' = [suppressed EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E m \in { x \in Msgs : ~intercepted[x] }:
                /\ intercepted' = [intercepted EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E c \in { x \in Conversations :
                          sinkEnabled /\ processActive
                            /\ ~visible(x) /\ (inShade[x] \/ hasPending(x)) }:
                /\ inShade' = [inShade EXCEPT ![c] = FALSE]
                /\ lastAction' = "ReconcileCancel"
                /\ lastArg' = c
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E c \in { x \in Conversations :
                          sinkEnabled /\ processActive
                            /\ visible(x) /\ ~alertable(x) }:
                /\ inShade' = [inShade EXCEPT ![c] = TRUE]
                /\ lastAction' = "ReconcileSilentPost"
                /\ lastArg' = c
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E m \in { x \in Msgs :
                          sinkEnabled /\ processActive
                            /\ eligible(x) /\ ~pendingPost[x]
                            /\ visible(convOf(x)) /\ alertable(convOf(x)) }:
                /\ prevAlerted' = [alerted EXCEPT ![m] = TRUE]
                /\ seenWhenAlerted' = [seenWhenAlerted EXCEPT ![m] = seen[m]]
                /\ suppressedWhenAlerted' = [suppressedWhenAlerted EXCEPT ![m] = suppressed[m]]
                /\ eligibleAtAlert' = [eligibleAtAlert EXCEPT ![m] = eligible(m)]
                /\ alerted' = [alerted EXCEPT ![m] = TRUE]
                /\ pendingPost' = [pendingPost EXCEPT ![m] = TRUE]
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, dismissed, alertPosts, inShade, processActive, crashes, sinkEnabled, prevDismissed>>
        \/ /\ \E m \in { x \in Msgs :
                          pendingPost[x] /\ processActive /\ sinkEnabled }:
                /\ pendingPost' = [pendingPost EXCEPT ![m] = FALSE]
                /\ inShade' = [inShade EXCEPT ![convOf(m)] = TRUE]
                /\ alertPosts' = [alertPosts EXCEPT ![m] = alertPosts[m] + 1]
                /\ lastAction' = "PostAlert"
                /\ lastArg' = m
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, processActive, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ processActive /\ crashes < MaxCrashes
           /\ processActive' = FALSE
           /\ crashes' = crashes + 1
           /\ lastAction' = "Other"
           /\ lastArg' = "none"
           /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ ~processActive
           /\ processActive' = TRUE
           /\ lastAction' = "Other"
           /\ lastArg' = "none"
           /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, crashes, sinkEnabled, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>
        \/ /\ \E b \in { x \in BOOLEAN : x # sinkEnabled }:
                /\ sinkEnabled' = b
                /\ lastAction' = "Other"
                /\ lastArg' = "none"
                /\ prevRead' = read
           /\ UNCHANGED <<arrived, read, seen, suppressed, intercepted, alerted, dismissed, pendingPost, alertPosts, inShade, processActive, crashes, seenWhenAlerted, suppressedWhenAlerted, eligibleAtAlert, prevDismissed, prevAlerted>>

Spec == Init /\ [][Next]_vars

\* END TRANSLATION

\* Invariants
TypeOK ==
  /\ arrived \in [Msgs -> BOOLEAN]
  /\ read \in [Msgs -> BOOLEAN]
  /\ seen \in [Msgs -> BOOLEAN]
  /\ suppressed \in [Msgs -> BOOLEAN]
  /\ intercepted \in [Msgs -> BOOLEAN]
  /\ alerted \in [Msgs -> BOOLEAN]
  /\ dismissed \in [Msgs -> BOOLEAN]
  /\ pendingPost \in [Msgs -> BOOLEAN]
  /\ alertPosts \in [Msgs -> Nat]
  /\ inShade \in [Conversations -> BOOLEAN]
  /\ processActive \in BOOLEAN
  /\ crashes \in 0..MaxCrashes
  /\ sinkEnabled \in BOOLEAN
  /\ seenWhenAlerted \in [Msgs -> BOOLEAN]
  /\ suppressedWhenAlerted \in [Msgs -> BOOLEAN]
  /\ eligibleAtAlert \in [Msgs -> BOOLEAN]
  /\ prevDismissed \in [Msgs -> BOOLEAN]
  /\ prevAlerted \in [Msgs -> BOOLEAN]
  /\ prevRead \in [Msgs -> BOOLEAN]
  /\ lastAction \in {"Init", "Other", "Dismiss", "ReconcileCancel",
                     "ReconcileSilentPost", "PostAlert"}
  /\ lastArg \in Conversations \cup Msgs \cup {"none"}

AlertAtMostOnce ==
  \A m \in Msgs : alertPosts[m] <= 1

AlertedImpliesPostedOrPending ==
  \A m \in Msgs : alerted[m] <=> (alertPosts[m] = 1 \/ pendingPost[m])

PendingImpliesAlerted ==
  \A m \in Msgs : pendingPost[m] => alerted[m]

NoAlertWhenSeenOrSuppressedOrReadOrDismissed ==
  \A m \in Msgs :
    alertPosts[m] = 1 => (~seenWhenAlerted[m] /\ ~suppressedWhenAlerted[m])

AlertOnlyWhenEligible ==
  \A m \in Msgs : alertPosts[m] = 1 => eligibleAtAlert[m]

DismissedStaysDismissed ==
  \A m \in Msgs : prevDismissed[m] => dismissed[m]

AlertedStaysAlerted ==
  \A m \in Msgs : prevAlerted[m] => alerted[m]

DismissDoesNotRead ==
  lastAction = "Dismiss" => (\A m \in Msgs : read[m] = prevRead[m])

DismissedNotInShadeAfterReconcile ==
  IF lastAction = "ReconcileCancel" THEN ~inShade[lastArg] ELSE TRUE

PresenceAfterReconcile ==
  IF lastAction = "ReconcileSilentPost" THEN inShade[lastArg]
  ELSE IF lastAction = "PostAlert" THEN inShade[convOf(lastArg)]
  ELSE TRUE

SafetyInvariants ==
  /\ TypeOK
  /\ AlertAtMostOnce
  /\ AlertedImpliesPostedOrPending
  /\ PendingImpliesAlerted
  /\ NoAlertWhenSeenOrSuppressedOrReadOrDismissed
  /\ AlertOnlyWhenEligible
  /\ DismissedStaysDismissed
  /\ AlertedStaysAlerted
  /\ DismissDoesNotRead
  /\ DismissedNotInShadeAfterReconcile
  /\ PresenceAfterReconcile
=============================================================================
