------------------------ MODULE TripRecovery ------------------------
EXTENDS Naturals

(* Project the database onto a single local trip and one older summary.
   All checkpoints of this trip are within the merge gap. The only
   competing checkpoint belongs to this same ID. *)
Empty == [older |-> FALSE, saved |-> FALSE, checkpoint |-> FALSE, points |-> FALSE]
Old == [Empty EXCEPT !.older = TRUE]
Count(d) == (IF d.older THEN 1 ELSE 0) + (IF d.saved THEN 1 ELSE 0)
Merge(d,s) ==
    [older |-> d.older \/ s.older, saved |-> d.saved \/ s.saved,
     checkpoint |-> d.checkpoint, points |-> d.points \/ ((d.saved \/ s.saved) /\ s.points)]

VARIABLES phase, late, db, shared, previous, decision, active
vars == <<phase,late,db,shared,previous,decision,active>>
Init ==
    /\ phase = "idle" /\ decision = "open" /\ active = FALSE /\ db = Empty
    /\ late \in BOOLEAN
    /\ shared \in (IF late THEN {Empty,Old} ELSE {Empty})
    /\ previous \in (IF late THEN {Empty,Old} ELSE {Empty})
    /\ (~late \/ shared = Old \/ previous = Old)

Record ==
    /\ phase = "idle" /\ phase' = "recording" /\ active' = TRUE
    /\ db' = [db EXCEPT !.checkpoint = TRUE, !.points = TRUE]
    /\ UNCHANGED <<late,shared,previous,decision>>

(* Manual finish while parked, before the merge gap runs out. The caller
   has either kept a summary or discarded a short stationary trip. *)
Finish ==
    /\ phase = "recording" /\ phase' = "finished" /\ active' = FALSE
    /\ decision' \in {"kept","discarded"}
    /\ db' = [db EXCEPT !.checkpoint = FALSE, !.saved = (decision' = "kept"),
                         !.points = (decision' = "kept")]
    /\ UNCHANGED <<late,shared,previous>>

Backup ==
    /\ ~late /\ phase \in {"recording","finished"}
    /\ db' = Merge(Merge(db,shared),previous) /\ shared' = db'
    /\ previous' = IF Count(shared) > 0 /\ Count(shared) >= Count(previous)
                    THEN shared ELSE previous
    /\ UNCHANGED <<late,phase,decision,active>>

(* The primary seeds an empty store. Otherwise the checkpoint stays local.
   Both generations contribute closed history. *)
Restart ==
    /\ phase \in {"recording","finished"} /\ phase' = "restarted"
    /\ LET seed == IF shared # Empty THEN shared ELSE previous
           file == IF late /\ db = Empty THEN seed ELSE db
           disk == IF late THEN Merge(Merge(file,shared),previous) ELSE file
       IN /\ active' = (disk.checkpoint /\ ~disk.saved)
          /\ db' = [disk EXCEPT !.checkpoint = active']
    /\ UNCHANGED <<late,shared,previous,decision>>

(* active tracks only the original trip. A new READY may open a different ID. *)
Ready ==
    /\ phase = "restarted" /\ phase' = "ready"
    /\ UNCHANGED <<late,db,shared,previous,decision,active>>
Next == Record \/ Finish \/ Backup \/ Restart \/ Ready
        \/ (phase = "ready" /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars

Safety ==
    /\ (active => db.checkpoint /\ ~db.saved)
    /\ (decision = "kept" => db.saved /\ ~active)
    /\ (phase \in {"restarted","ready"} /\ late => db.older)
    /\ (phase = "recording" => active /\ db.points)

DiscardStaysClosed == decision # "discarded" \/ (~active /\ ~db.checkpoint /\ ~db.points)
FirstTripSurvives == phase # "restarted" \/ decision # "open" \/ (active /\ db.points)
=====================================================================
