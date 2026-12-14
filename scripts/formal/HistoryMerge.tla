------------------------- MODULE HistoryMerge -------------------------
EXTENDS Naturals, FiniteSets

(* Local file at both limits. ID 1 is the oldest detailed trip and the
   oldest range cycle. Trip 0 exists only as an archived summary.
   A missing route exempts that trip from point pruning. *)
Original == [trips |-> 1..30, points |-> 1..30, cycles |-> 1..40, samples |-> 1..40]
Archive == [Original EXCEPT !.trips = 0..30]
Empty == [trips |-> {}, points |-> {}, cycles |-> {}, samples |-> {}]
Recent(ids, limit) == {id \in ids : Cardinality({n \in ids : n > id}) < limit}
Merge(d,s,built) ==
    LET trips == d.trips \cup s.trips
        detail == Recent(trips, 30) \cup (IF built THEN {} ELSE {1})
        cycles == Recent(d.cycles \cup s.cycles, 40)
    IN [trips |-> trips, points |-> (d.points \cup s.points) \cap detail,
        cycles |-> cycles, samples |-> (d.samples \cup s.samples) \cap cycles]

VARIABLES db, source, route, detailKept, step
vars == <<db,source,route,detailKept,step>>
Init ==
    /\ db = Original /\ source \in {"shared","previous","both"}
    /\ route \in BOOLEAN /\ detailKept = TRUE /\ step = "local"

CloseTrip ==
    /\ step = "local" /\ 31 \notin db.trips
    /\ db' = [db EXCEPT !.trips = @ \cup {31},
                 !.points = (@ \cup {31}) \ (IF route THEN {1} ELSE {})]
    /\ detailKept' = ~route
    /\ UNCHANGED <<source,route,step>>
NewCycle ==
    /\ step = "local" /\ 41 \notin db.cycles
    /\ db' = [db EXCEPT !.cycles = 2..41, !.samples = 2..41]
    /\ UNCHANGED <<source,route,step,detailKept>>
Absorb ==
    /\ step \in {"local","shared"}
    /\ step' = IF step = "local" THEN "shared" ELSE "previous"
    /\ db' = Merge(db, IF source = step' \/ source = "both" THEN Archive ELSE Empty, route)
    /\ UNCHANGED <<source,route,detailKept>>
Next == CloseTrip \/ NewCycle \/ Absorb \/ (step = "previous" /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars

(* Use route completion and the new trip as evidence of the pruning
   decision. The flag itself is part of the outcome under test. *)
PrunedDetailStaysAbsent ==
    (route /\ 31 \in db.trips) => (~detailKept /\ 1 \notin db.points)
RangeBound == Cardinality(db.cycles) <= 40 /\ Cardinality(db.samples) <= 40

Safety ==
    /\ db.points \subseteq db.trips /\ db.samples \subseteq db.cycles
    /\ (~route => 1 \in db.points /\ detailKept)
    /\ (step = "previous" => 0 \in db.trips /\ 1..30 \subseteq db.trips)
    /\ (step = "local" => PrunedDetailStaysAbsent /\ RangeBound)
=======================================================================
