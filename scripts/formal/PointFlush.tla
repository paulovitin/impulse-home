-------------------------- MODULE PointFlush --------------------------
EXTENDS Naturals

(* One pending batch in TripRecorder. A failed insert rolls back all rows.
   A retry starts the same transaction with the same points. *)
Rows == 1..2
VARIABLES cursor, written, pending, phase
vars == <<cursor,written,pending,phase>>
Init == cursor = 1 /\ written = {} /\ pending = Rows /\ phase = "writing"

Insert ==
    /\ phase = "writing" /\ cursor \in Rows
    /\ written' = written \cup {cursor} /\ cursor' = cursor + 1
    /\ UNCHANGED <<pending,phase>>
ReturnMinusOne ==
    /\ phase = "writing" /\ cursor \in Rows
    /\ phase' = "failed" /\ written' = {} /\ UNCHANGED <<pending,cursor>>
Rollback ==
    /\ phase = "writing"
    /\ phase' = "aborted" /\ written' = {} /\ UNCHANGED <<pending,cursor>>
Retry ==
    /\ phase \in {"failed","aborted"}
    /\ phase' = "writing" /\ cursor' = 1 /\ UNCHANGED <<pending,written>>
Commit ==
    /\ phase = "writing" /\ cursor = 3 /\ phase' = "committed"
    /\ UNCHANGED <<cursor,written,pending>>
Acknowledge ==
    /\ phase = "committed" /\ phase' = "done" /\ pending' = {}
    /\ UNCHANGED <<written,cursor>>
Next == Insert \/ ReturnMinusOne \/ Rollback \/ Retry \/ Commit \/ Acknowledge
        \/ (phase \in {"done","aborted"} /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars

Safety ==
    /\ cursor \in 1..3 /\ written \subseteq 1..(cursor-1)
    /\ (phase # "done" => pending = Rows)
    /\ (phase \in {"aborted","failed"} => written = {})
NoLostPoint == pending \cup written = Rows
=======================================================================
