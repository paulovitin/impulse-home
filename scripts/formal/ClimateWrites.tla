-------------------------- MODULE ClimateWrites --------------------------
EXTENDS Naturals, Sequences, TLC, NativeTrace

(* One supported key, two different values. IDs stand for Signal identity
   and the distinct values let a late acknowledgement identify its owner.
   Dispatch is the 320 ms callback. It can also be cancelled before firing. *)
VARIABLES issued, stage, pending, demo, slot, cancelled, queued, retried
vars == <<issued, stage, pending, demo, slot, cancelled, queued, retried>>
IDs == 1..2
Times == <<0,259,260,261,1999,2000,2001,3999,4000>>
Age == Times[slot]
Phase == IF pending = 0 THEN 0 ELSE IF Age < 2000 THEN 1 ELSE 2
Shown == IF stage # 0 THEN 1 ELSE Phase

Init ==
    /\ issued = 0 /\ stage = 0 /\ pending = 0 /\ slot = 1
    /\ demo = FALSE /\ cancelled = FALSE /\ queued = {} /\ retried = <<>>

Stage ==
    /\ issued < 2 /\ issued' = issued + 1 /\ stage' = issued + 1
    /\ cancelled' = (pending # 0)
    /\ UNCHANGED <<pending, demo, slot, queued, retried>>

Start(i, simulated) ==
    /\ pending' = i /\ demo' = simulated /\ slot' = 1 /\ stage' = 0
    /\ cancelled' = FALSE /\ UNCHANGED <<queued, retried>>
Direct ==
    /\ issued < 2 /\ issued' = issued + 1
    /\ \E simulated \in BOOLEAN : Start(issued + 1, simulated)
Dispatch ==
    /\ stage # 0 /\ UNCHANGED issued /\ Start(stage, FALSE)
CancelDraft ==
    /\ stage # 0 /\ stage' = 0
    /\ UNCHANGED <<issued, pending, demo, slot, cancelled, queued, retried>>

Clear == pending' = 0 /\ slot' = 1 /\ demo' = FALSE /\ cancelled' = FALSE
Confirm(i) ==
    /\ i \in 1..issued /\ UNCHANGED <<issued, stage, queued, retried>>
    /\ IF ~demo /\ i = pending THEN Clear
       ELSE UNCHANGED <<pending, slot, demo, cancelled>>
Reset ==
    /\ (stage # 0 \/ pending # 0) /\ Clear /\ stage' = 0
    /\ UNCHANGED <<issued, queued, retried>>

(* A posted retry can wait on the looper until its deadline. The pending
   entry is still present until the expiry callback actually runs. *)
Deadline ==
    /\ pending \in queued /\ Age < 4000 /\ slot' = Len(Times)
    /\ UNCHANGED <<issued,stage,pending,demo,cancelled,queued,retried>>

(* The expiry callback can arrive late, even after both deadlines. *)
Timer ==
    /\ pending # 0 /\ UNCHANGED <<issued, stage, retried>>
    /\ \E t \in (IF Age = 4000 THEN {slot} ELSE (slot+1)..Len(Times)) :
         IF Times[t] >= (IF demo THEN 260 ELSE 4000)
         THEN Clear /\ UNCHANGED queued
         ELSE /\ slot' = t /\ UNCHANGED <<pending, demo, cancelled>>
              /\ queued' = IF Age < 2000 /\ Times[t] >= 2000 /\ ~cancelled
                            THEN queued \cup {pending} ELSE queued

Deliver ==
    /\ \E i \in queued :
         /\ queued' = queued \ {i}
         /\ retried' = IF pending = i /\ stage = 0 /\ ~cancelled /\ ~demo /\ Age < 4000
                       THEN Append(retried, i) ELSE retried
    /\ UNCHANGED <<issued, stage, pending, demo, slot, cancelled>>

Next == Stage \/ Direct \/ Dispatch \/ CancelDraft \/ Reset \/ Deadline \/ Timer \/ Deliver
        \/ (\E i \in IDs : Confirm(i))
        \/ (pending = 0 /\ stage = 0 /\ queued = {} /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars /\ WF_vars(Dispatch) /\ WF_vars(Timer) /\ WF_vars(Deliver)

ClockMatches ==
    /\ \A t \in {Times[i] : i \in DOMAIN Times} :
        /\ Observe("Deadline", <<"stage", ToString(t)>>) = <<1,0>>
        /\ Observe("Deadline", <<"demo", ToString(t)>>) =
            (IF t < 260 THEN <<1,260-t>> ELSE <<0,0>>)
        /\ Observe("Deadline", <<"real", ToString(t)>>) =
            (IF t < 2000 THEN <<1,2000-t>> ELSE IF t < 4000 THEN <<2,4000-t>> ELSE <<0,0>>)

Safety ==
    /\ issued \in 0..2 /\ pending \in 0..issued /\ stage \in 0..issued
    /\ (stage # 0 => stage > pending /\ Shown = 1)
    /\ (demo => Age < 260) /\ (Age = 4000 => pending # 0 /\ Phase = 2 /\ ~demo)
    /\ queued \subseteq 1..issued
    /\ retried \in {<<>>, <<1>>, <<2>>, <<1,2>>}

Ownership ==
    [][ /\ (retried' # retried =>
            /\ pending # 0 /\ pending \in (queued \ queued') /\ ~cancelled
            /\ retried' = Append(retried, pending) /\ ~demo
            /\ stage = 0 /\ Shown = 2 /\ Age \in 2000..3999)
        /\ (\A i \in IDs : (Confirm(i) /\ (i # pending \/ demo)) =>
            UNCHANGED <<stage,pending,slot>>)
        /\ (pending # 0 /\ pending' = pending => slot' >= slot)
        /\ (Timer /\ stage # 0 => stage' = stage /\ Shown' = 1) ]_vars

Settles == <>[](pending = 0 /\ stage = 0 /\ queued = {})
=========================================================================
