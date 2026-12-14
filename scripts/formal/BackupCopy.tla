-------------------------- MODULE BackupCopy --------------------------
EXTENDS Naturals

(* The backup is armed. Both files are readable and counts permit copying.
   A map writer may commit once. The snapshot transaction blocks a
   competing writer until the last chunk has been read. *)
VARIABLES step, first, second, writer, prefix, published
vars == <<step,first,second,writer,prefix,published>>
Results == {"ok","busy","empty","exception"}
Revision == IF writer = "visible" THEN 2 ELSE 1
Init ==
    /\ step = "before" /\ first = "unset" /\ second = "unset"
    /\ writer = "idle" /\ prefix = 0 /\ published = <<0,0>>

(* Both checkpoints require an explicit successful result. *)
Checkpoint ==
    /\ step \in {"before","merged"}
    /\ \E result \in Results :
        /\ first' = IF step = "before" THEN result ELSE first
        /\ second' = IF step = "merged" THEN result ELSE second
        /\ step' = IF result # "ok" THEN "stopped"
                   ELSE IF step = "before" THEN "merged" ELSE "copy"
    /\ UNCHANGED <<writer,prefix,published>>

MapCommit ==
    /\ step \in {"copy","reading"} /\ writer = "idle"
    /\ writer' \in (IF step = "reading" THEN {"blocked"} ELSE {"wal","visible"})
    /\ UNCHANGED <<step,first,second,prefix,published>>
Unblock ==
    /\ step = "stopped" /\ writer = "blocked" /\ writer' \in {"wal","visible"}
    /\ UNCHANGED <<step,first,second,prefix,published>>
ReadPrefix ==
    /\ step = "copy" /\ step' = "reading" /\ prefix' = Revision
    /\ UNCHANGED <<first,second,writer,published>>
Finish ==
    /\ step = "reading" /\ step' = "stopped"
    /\ published' \in {published, <<prefix, Revision>>}
    /\ UNCHANGED <<first,second,writer,prefix>>
Next == Checkpoint \/ MapCommit \/ ReadPrefix \/ Finish \/ Unblock
        \/ (step = "stopped" /\ writer # "blocked" /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars /\ WF_vars(Next)
Settles == <>(step = "stopped" /\ writer # "blocked")

Safety ==
    /\ (first = "busy" \/ second = "busy" => published = <<0,0>>)
    /\ (published # <<0,0>> => step = "stopped" /\ first = "ok" /\ second = "ok")
    /\ (writer # "visible" => published[1] = published[2])
ExceptionKeepsBackup == second # "exception" \/ published = <<0,0>>
EmptyKeepsBackup == second # "empty" \/ published = <<0,0>>
(* Isolate the concurrent writer from checkpoint errors. *)
ConsistentSnapshot ==
    (first = "ok" /\ second = "ok") => published[1] = published[2]
=======================================================================
