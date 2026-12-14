------------------------- MODULE InstallUpdate -------------------------
(* Abstract deployment control flow only. The previous version, including
   its private data, is present at entry. No installer is invoked. *)
VARIABLES target, step, package, data
vars == <<target,step,package,data>>
Init ==
    /\ target \in {"car","emulator"} /\ step = "install"
    /\ package = "old" /\ data = TRUE

Attempts == {"install","pm","retry"}
Terminal == {"success","failure","incompatible"}
Success ==
    /\ step \in Attempts /\ step' = "success" /\ package' = "new"
    /\ UNCHANGED <<target,data>>
Failure ==
    /\ step \in Attempts \cup {"push"}
    /\ step' = IF target = "car" /\ step = "install" THEN "push" ELSE "failure"
    /\ UNCHANGED <<target,package,data>>
Mismatch ==
    /\ step \in Attempts /\ step' = "incompatible"
    /\ UNCHANGED <<target,package,data>>
Push ==
    /\ step = "push" /\ step' = "pm" /\ UNCHANGED <<target,package,data>>
Reconnect ==
    /\ step = "pm" /\ step' = "retry" /\ UNCHANGED <<target,package,data>>
Next == Success \/ Failure \/ Mismatch \/ Push \/ Reconnect
        \/ (step \in Terminal /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars /\ WF_vars(Next)
Settles == <>(step \in Terminal)

Safety ==
    /\ (step = "success" => package = "new")
    /\ (step \in {"push","pm","retry"} => target = "car")
Preserved == data /\ (step # "success" => package = "old")
CarPreserved == target = "car" => Preserved
EmulatorPreserved == target = "emulator" => Preserved
=======================================================================
