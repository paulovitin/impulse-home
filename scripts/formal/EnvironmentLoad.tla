------------------------ MODULE EnvironmentLoad ------------------------
EXTENDS Naturals

(* Two distinct user selections. Each can start at most one fallback.
   A job represents either outstanding IO or its posted completion. *)
VARIABLES selections, generation, fallback, jobs, installed, settled, released
vars == <<selections, generation, fallback, jobs, installed, settled, released>>
IDs == 1..4
Init ==
    /\ selections = 0 /\ generation = 0 /\ jobs = {}
    /\ installed = 0 /\ settled = 0 /\ fallback = FALSE /\ released = FALSE

Select ==
    /\ ~released /\ selections < 2
    /\ selections' = selections + 1 /\ generation' = generation + 1
    /\ jobs' = jobs \cup {generation + 1} /\ fallback' = FALSE
    /\ UNCHANGED <<installed, settled, released>>

Complete(i, success) ==
    /\ i \in jobs
    /\ UNCHANGED <<selections, released>>
    /\ LET rest == jobs \ {i} IN
       IF released \/ i # generation
       THEN /\ jobs' = rest /\ UNCHANGED <<generation, fallback, installed, settled>>
       ELSE IF ~success /\ installed = 0 /\ ~fallback
            THEN /\ generation' = generation + 1 /\ fallback' = TRUE
                 /\ jobs' = rest \cup {generation + 1}
                 /\ UNCHANGED <<installed, settled>>
            ELSE /\ jobs' = rest /\ settled' = generation
                 /\ installed' = IF success THEN i ELSE installed
                 /\ UNCHANGED <<generation, fallback>>

Release ==
    /\ ~released /\ released' = TRUE
    /\ UNCHANGED <<selections, generation, fallback, jobs, installed, settled>>

Resolve == \E i \in IDs, ok \in BOOLEAN : Complete(i,ok)
Next == Select \/ Release \/ Resolve \/ (jobs = {} /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars /\ WF_vars(Resolve)

Safety ==
    /\ selections \in 0..2 /\ generation \in selections..(2*selections)
    /\ jobs \subseteq 1..generation
    /\ installed \in 0..settled /\ settled \in 0..generation
    /\ (~released => ((settled # generation) = (generation \in jobs)))
    /\ (fallback => generation > selections)

(* A consumed stale callback, even a successful one, cannot update the scene. *)
Ownership ==
    [][ /\ (released => UNCHANGED <<installed, settled, generation>>)
        /\ ((jobs \ jobs') \ {generation} # {} =>
            UNCHANGED <<generation, fallback, installed, settled>>)
        /\ (installed' # installed => ~released /\ installed' = generation
             /\ generation \in (jobs \ jobs') /\ settled' = generation)
        /\ (settled' # settled => ~released /\ settled' = generation
             /\ generation \in (jobs \ jobs'))
        /\ (generation' > generation /\ selections' = selections =>
            installed = 0 /\ ~fallback /\ fallback') ]_vars

Settles == <>[](jobs = {} /\ (released \/ generation = settled))
=======================================================================
