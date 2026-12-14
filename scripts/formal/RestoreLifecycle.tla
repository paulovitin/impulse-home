----------------------- MODULE RestoreLifecycle -----------------------
EXTENDS Naturals

(* Two generations and two foreground time quanta. An old decode or
   presented frame can arrive after cancellation or a change of trim.
   pending and frames are outstanding callbacks, including obsolete ones. *)
VARIABLES token, pending, frames, phase, photo, remaining, foreground
vars == <<token,pending,frames,phase,photo,remaining,foreground>>
IDs == 1..2

Init ==
    /\ token = 1 /\ pending = {1} /\ frames = {}
    /\ phase = "reading" /\ photo = 0 /\ remaining = 0
    /\ foreground = TRUE

Replace ==
    /\ token = 1 /\ phase # "released"
    /\ token' = 2 /\ pending' = pending \cup {2}
    /\ phase' = "reading" /\ photo' = 0 /\ remaining' = 0
    /\ UNCHANGED <<frames,foreground>>

Clear(to) ==
    /\ phase' = to /\ photo' = 0 /\ remaining' = 0

Stop ==
    /\ phase # "released"
    /\ (Clear("released") \/ (phase \in {"reading","photo"} /\ Clear("cancelled")))
    /\ UNCHANGED <<token,pending,frames,foreground>>

Visibility ==
    /\ phase # "released" /\ foreground' = ~foreground
    /\ UNCHANGED <<token,pending,frames,phase,photo,remaining>>

Decode(i) ==
    /\ i \in pending /\ pending' = pending \ {i}
    /\ UNCHANGED <<token,foreground>>
    /\ IF i = token /\ phase = "reading"
          THEN \/ /\ phase' = "photo" /\ photo' = i /\ remaining' = 2
                  /\ frames' = frames \cup {i}
               \/ /\ Clear("fallback") /\ UNCHANGED frames
          ELSE UNCHANGED <<phase,photo,frames,remaining>>

Present(i) ==
    /\ i \in frames /\ frames' = frames \ {i}
    /\ UNCHANGED <<token,pending,foreground>>
    /\ IF i = token /\ phase = "photo"
          THEN Clear("live")
          ELSE UNCHANGED <<phase,photo,remaining>>

Tick ==
    /\ phase = "photo" /\ foreground
    /\ IF remaining = 1 THEN Clear("fallback")
          ELSE /\ remaining' = remaining - 1 /\ UNCHANGED <<phase,photo>>
    /\ UNCHANGED <<token,pending,frames,foreground>>

Resolve == \E i \in IDs : Decode(i)
Done == phase = "released" /\ pending = {} /\ frames = {} /\ UNCHANGED vars
Next == Done \/ Replace \/ Stop \/ Visibility \/ Resolve \/ (\E i \in IDs : Present(i)) \/ Tick
Spec == Init /\ [][Next]_vars /\ WF_vars(Resolve) /\ WF_vars(Tick)

WellFormed ==
    /\ token \in IDs /\ pending \subseteq IDs /\ frames \subseteq IDs
    /\ phase \in {"reading","photo","live","fallback","released","cancelled"}
    /\ remaining \in 0..2 /\ photo \in 0..2 /\ foreground \in BOOLEAN
    /\ (phase = "reading" => token \in pending)
    /\ IF phase = "photo" THEN photo = token /\ token \in frames /\ remaining > 0
          ELSE photo = 0 /\ remaining = 0

ReleaseIsFinal == [](phase = "released" => [](phase = "released"))
PausedBudget == [][(~foreground /\ phase = "photo" /\ phase' = "photo" => remaining' = remaining)]_vars
(* Neither decoding nor a stuck renderer may leave a photo forever when
   the UI remains in the foreground and the looper makes progress. *)
Settles == (<>[]foreground) => <>[](phase \notin {"reading","photo"})
=======================================================================
