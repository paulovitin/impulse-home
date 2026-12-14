---------------------------- MODULE Dashboard ----------------------------
EXTENDS Naturals, Sequences, NativeTrace, TLC

CONSTANT Domain
VARIABLES history, state
Bit(p) == IF p THEN 1 ELSE 0

(* Independent slices keep the complete history for replay through Java.
   A state is checked at every prefix, including the empty input. *)
OpeningCase == [depth |-> 5, alphabet |-> {"raise","lower","closed","partial","open","timeout","reset"},
                initial |-> [target |-> 0, reported |-> 0, pending |-> FALSE, buffered |-> FALSE]]
Cases == [
    Preview  |-> [depth |-> 6, alphabet |-> {"mount","pause","resume","wait","present"},
                  initial |-> [remaining |-> 0, visible |-> FALSE]],
    Prefetch |-> [depth |-> 6, alphabet |-> {"cache","newer","clear","a","b"},
                  initial |-> [slot |-> "empty", discarded |-> 0, delivered |-> 0]],
    Corners  |-> [depth |-> 6, alphabet |-> {"all","left","right","front","short","timeout"},
                  initial |-> {}],
    Power    |-> [depth |-> 6, alphabet |-> {"drive","regen","minute","unknown","reset"},
                  initial |-> [age |-> 2, regen |-> FALSE]],
    Window   |-> OpeningCase,
    Roof     |-> OpeningCase,
    Frames   |-> [depth |-> 6, alphabet |-> {"first","second","replace","incomplete","reset"},
                  initial |-> [first |-> 0, second |-> 0]],
    Camera   |-> [depth |-> 6, alphabet |-> {"event","gesture","finish","drive","stop"},
                  initial |-> [held |-> FALSE, manual |-> FALSE, half |-> FALSE, restore |-> FALSE, cycle |-> FALSE]],
    Weather  |-> [depth |-> 7, alphabet |-> {"air","sky","later","rollback"},
                  initial |-> [air |-> 0, sky |-> 0]],
    Editor   |-> [depth |-> 7, alphabet |-> {"drag","reverse","up","cancel"},
                  initial |-> [offset |-> FALSE, dragged |-> FALSE, result |-> 0]],
    TripLoad |-> [depth |-> 8, alphabet |-> {"old","current","empty"},
                  initial |-> [retries |-> 0, result |-> 0]],
    Climate  |-> [depth |-> 5, alphabet |-> {"notify","local","timer","revoke","grant","lost","close"},
                  initial |-> [grant |-> TRUE, waiting |-> FALSE, show |-> FALSE]],
    Pacing   |-> [depth |-> 7, alphabet |-> {"late","fast","repeat","idle","take"},
                  initial |-> [late |-> 0, seen |-> FALSE, delayed |-> FALSE, ticket |-> FALSE]],
    Setup    |-> [depth |-> 6, alphabet |-> {"loading","retry","ready","success","fail"},
                  initial |-> [pending |-> FALSE, accepted |-> 0]],
    Rail     |-> [depth |-> 6, alphabet |-> {"body","menu","move","cancel","hold","up"},
                  initial |-> [press |-> "none", action |-> FALSE]],
    Queue    |-> [depth |-> 7, alphabet |-> {"a","b","clear","flush"},
                  initial |-> [pending |-> 0, factor |-> 1, posted |-> 0, sent |-> 0]],
    Session  |-> [depth |-> 5, alphabet |-> {"car","app","flow","media","nav","direct","flush","reset"},
                  initial |-> [queue |-> <<>>, posted |-> 0, sent |-> 0]],
    Guidance |-> [depth |-> 5, alphabet |-> {"on","off","far","near","cancel","tick","before","gap","hour"},
                  initial |-> [open |-> TRUE, now |-> 10000, parked |-> 0, nav |-> "none",
                               last |-> 0, starts |-> 1, ends |-> 0]],
    Closure  |-> [depth |-> 4, alphabet |-> {"second","minuteLessOne","short","edge","idle","finish"},
                  initial |-> [distance |-> 0, drive |-> 0, kept |-> 0, discarded |-> 0]],
    Trip     |-> [depth |-> 5, alphabet |-> {"on","off","tick","gap","finish","sleep","restart"},
                  initial |-> [mode |-> "closed", started |-> 0, ended |-> 0]],
    Restore  |-> [depth |-> 7, alphabet |-> {"a","b","cancel","release"},
                  initial |-> [owner |-> "", released |-> FALSE]],
    Import   |-> [depth |-> 6, alphabet |-> {"a","b","saveA","saveB","preset","cancel"},
                  initial |-> [owner |-> "", active |-> 0, stored |-> 0]],
    Playback |-> [depth |-> 6, alphabet |-> {"a","b","seek","empty","tick"},
                  initial |-> [track |-> "", source |-> 0, position |-> 0]]
]
Model == Cases[Domain]

(* A timer spends one request. Events are 500 ms apart, past both the
   notification grace period and the simulated local quiet interval. *)
Climate(s,e) ==
    [grant |-> IF e = "grant" THEN TRUE ELSE s.grant /\ e # "revoke",
     waiting |-> s.grant /\ (e = "notify" \/ (s.waiting /\ e = "grant")),
     show |-> s.waiting /\ s.grant /\ e = "timer"]

(* The seven-event window is shorter than the cooldown of 65 frames.
   An idle step exceeds both the continuity and recovery windows. *)
Pacing(s,e) ==
    LET fresh == e = "late" \/ (e = "repeat" /\ ~s.seen)
        streak == IF fresh THEN s.late + 1 ELSE IF e = "take" THEN s.late ELSE 0
    IN [late |-> streak,
        seen |-> e \in {"late","fast","repeat"} \/ (s.seen /\ e # "idle"),
        delayed |-> e = "take" /\ s.ticket,
        ticket |-> fresh /\ (s.ticket \/ streak = 5)]

Setup(s,e) ==
    [pending |-> e \in {"loading","retry"},
     accepted |-> s.accepted + Bit(e = "ready" \/ (e = "success" /\ s.pending))]

Rail(s,e) ==
    [press |-> IF e \in {"body","menu"} THEN e ELSE "none",
     action |-> (e = "hold" /\ s.press # "none") \/ (e = "up" /\ s.press = "menu")]

(* Base 3 encodes FIFO order, including repeated inputs. *)
Queue(s,e) ==
    IF e \in {"a","b"} THEN
        [s EXCEPT !.pending = 3 * @ + (IF e = "a" THEN 1 ELSE 2),
                  !.factor = 3 * @, !.posted = @ + Bit(s.pending = 0)]
    ELSE [s EXCEPT !.sent = IF e = "flush" THEN @ * s.factor + s.pending ELSE @,
                   !.pending = 0, !.factor = 1]

(* The main looper flushes a direct control after older readings. On
   service change only media and navigation from the old queue survive.
   Base seven preserves order and repeated pulses without delimiters. *)
RECURSIVE Encode(_,_)
Encode(n,q) == IF q = <<>> THEN n ELSE Encode(7 * n + Head(q), Tail(q))
Session(s,e) ==
    LET enqueue == e \notin {"reset","flush","direct"}
        q == CASE e = "reset" -> SelectSeq(s.queue, LAMBDA k: k \in {4,5})
               [] e = "flush" -> s.queue
               [] OTHER -> Append(s.queue, [car |-> 1, app |-> 2, flow |-> 3,
                                              media |-> 4, nav |-> 5, direct |-> 6][e])
    IN [queue |-> IF enqueue THEN q ELSE <<>>,
        posted |-> s.posted + Bit(enqueue /\ s.queue = <<>>),
        sent |-> IF enqueue THEN s.sent ELSE Encode(s.sent,q)]

(* The engine starts READY. Only clock inputs advance time and deliver a
   tick. A stopped route at 300 m does not hold the trip, at 301 m it can. *)
Guidance(s,e) ==
    LET clock == e \in {"tick","before","gap","hour"}
        now == s.now + (CASE e = "tick" -> 1 [] e = "before" -> 599999
                          [] e = "gap" -> 600000 [] e = "hour" -> 3600000 [] OTHER -> 0)
        hold == s.nav = "far" /\ now - s.last < 3600000
        ends == (clock \/ e = "on") /\ s.parked > 0 /\ now - s.parked >= 600000 /\ ~hold
        starts == e = "on" /\ (~s.open \/ ends)
        active == (s.open /\ ~ends) \/ starts
        changes == active /\ e \in {"far","near"} /\ s.nav # "done"
    IN [open |-> active, now |-> now,
        parked |-> IF ~active \/ e = "on" THEN 0
                   ELSE IF e = "off" /\ s.parked = 0 THEN now ELSE s.parked,
        nav |-> CASE ~active \/ starts -> "none" [] changes -> e
                  [] e = "cancel" /\ s.nav # "none" -> "done" [] OTHER -> s.nav,
        last |-> IF changes THEN now ELSE s.last,
        starts |-> s.starts + Bit(starts), ends |-> s.ends + Bit(ends)]

(* Integer km/h times ms. A manual finish while READY opens a fresh trip. *)
Closure(s,e) ==
    LET dt == CASE e = "second" -> 1000 [] e = "minuteLessOne" -> 59000
                [] e = "short" -> 9999 [] e = "edge" -> 10000 [] OTHER -> 0
        keep == s.distance >= 720000 \/ s.drive >= 60000
    IN IF e = "finish" THEN [distance |-> 0, drive |-> 0,
            kept |-> s.kept + Bit(keep), discarded |-> s.discarded + Bit(~keep)]
       ELSE [s EXCEPT !.drive = @ + dt,
                      !.distance = @ + dt * (IF e \in {"short","edge"} THEN 72 ELSE 1)]

(* No navigation. 'gap' advances a full merge interval, all other
   inputs one second. A manual finish while ready starts a new trip. *)
Trip(s,e) ==
    LET ends == s.mode # "closed" /\
                 (e \in {"finish","sleep"} \/ (e = "gap" /\ s.mode = "parked"))
        opens == (e = "on" /\ s.mode = "closed") \/ (e = "finish" /\ s.mode = "ready")
    IN [mode |-> IF opens \/ e = "on" THEN "ready" ELSE IF ends THEN "closed"
                 ELSE IF e \in {"off","restart"} /\ s.mode = "ready" THEN "parked" ELSE s.mode,
        started |-> s.started + Bit(opens), ended |-> s.ended + Bit(ends)]

Restore(s,e) ==
    [owner |-> IF e \in {"a","b"} /\ ~s.released THEN e ELSE "",
     released |-> e = "release" \/ s.released]

Import(s,e) ==
    LET result == IF e = "saveA" THEN "a" ELSE "b"
        id == IF result = "a" THEN 1 ELSE 2
    IN CASE e \in {"a","b"} -> [s EXCEPT !.owner = e]
         [] e = "cancel" -> [s EXCEPT !.owner = ""]
         [] e = "preset" -> [s EXCEPT !.owner = "", !.active = 0]
         [] s.owner = result -> [owner |-> "", active |-> id, stored |-> id]
         [] OTHER -> s

Playback(s,e) ==
    LET key == IF e = "seek" THEN "a" ELSE e
        pos == IF e = "seek" THEN 300 ELSE 100
    IN IF e = "tick" THEN [s EXCEPT !.position = IF s.track = "empty" THEN @ ELSE 200]
       ELSE IF e = "empty" THEN [track |-> "empty", source |-> 0, position |-> 0]
       ELSE IF key = s.track /\ pos = s.source THEN s
       ELSE [track |-> key, source |-> pos, position |-> pos]

(* Local mesh targets between animation ticks. A window endpoint acknowledges
   immediately. The roof buffers feedback until its motion deadline. *)
Opening(s,e) ==
    LET glass == Domain = "Window"
        report == CASE e = "open" -> 100 [] e = "closed" -> 0 [] OTHER -> IF glass THEN 45 ELSE 25
        hold == s.pending /\ ~(glass /\ report = s.target /\ report # 45)
    IN CASE e \in {"raise","lower"} ->
                [s EXCEPT !.target = IF e = "raise" THEN 100 ELSE 0,
                          !.pending = TRUE, !.buffered = glass]
         [] e = "timeout" ->
                [s EXCEPT !.pending = FALSE, !.buffered = FALSE,
                          !.target = IF s.pending /\ s.buffered THEN s.reported ELSE @]
         [] e = "reset" ->
                [OpeningCase.initial EXCEPT !.target = IF s.pending THEN s.reported ELSE s.target]
         [] OTHER -> [target |-> IF hold THEN s.target ELSE report, reported |-> report,
                      pending |-> hold, buffered |-> hold]

Frames(s,e) ==
    CASE e = "first" -> [s EXCEPT !.first = 2]
      [] e = "replace" -> [s EXCEPT !.first = 3]
      [] e = "incomplete" -> [s EXCEPT !.first = 0]
      [] e = "second" -> [s EXCEPT !.second = 3]
      [] e = "reset" -> Model.initial

Camera(s,e) ==
    [held |-> (s.held \/ e = "event") /\ e # "finish",
     manual |-> s.held /\ (s.manual \/ e = "gesture") /\ e # "finish",
     half |-> IF s.held \/ e \in {"stop","gesture"} THEN FALSE ELSE
                 IF e = "drive" THEN ~s.half ELSE s.half,
     restore |-> s.held /\ ~s.manual /\ e = "finish",
     cycle |-> ~s.held /\ s.half /\ e = "drive"]

Remaining(age,e,source) ==
    IF e = source THEN 2 ELSE IF e = "later" THEN IF age > 0 THEN age - 1 ELSE 0
    ELSE IF e = "rollback" THEN IF age = 1 THEN 2 ELSE 0 ELSE age

Weather(s,e) == [air |-> Remaining(s.air,e,"air"), sky |-> Remaining(s.sky,e,"sky")]
Expiry(s) == IF s.sky = 0 \/ (s.air > 0 /\ s.air < s.sky) THEN s.air ELSE s.sky

Editor(s,e) ==
    IF e \in {"cancel","up"} THEN
        [Model.initial EXCEPT !.result = IF e = "up" /\ s.dragged THEN 2 ELSE Bit(s.offset)]
    ELSE [offset |-> s.offset \/ e = "drag", dragged |-> e = "drag", result |-> 0]

TripLoad(s,e) ==
    IF e = "current" THEN [retries |-> 0, result |-> 1] ELSE
    IF s.retries = 3 THEN [retries |-> 0, result |-> 2] ELSE [retries |-> s.retries + 1, result |-> 3]

Preview(s,e) ==
    [visible |-> e = "resume" \/ (s.visible /\ e # "pause"),
     remaining |-> CASE e = "mount" -> 2 [] e = "present" -> 0
                   [] e = "wait" /\ s.visible /\ s.remaining > 0 -> s.remaining - 1
                   [] OTHER -> s.remaining]

Prefetch(s,e) ==
    LET read == e \in {"a","b"}
        hit == s.slot = "fresh" /\ e = "a"
        evicts == s.slot # "empty" /\ ~hit /\ e # "newer"
    IN [slot |-> IF e = "cache" THEN "fresh" ELSE
                    IF e = "newer" /\ s.slot # "empty" THEN "old" ELSE "empty",
        discarded |-> s.discarded + Bit(evicts),
        delivered |-> IF hit THEN 1 ELSE IF read THEN 2 ELSE 0]

Corners(s,e) ==
    CASE e = "all" -> {"fl","fr","rl","rr"}
      [] e = "left" -> s \ {"fl","rl"}
      [] e = "right" -> s \ {"fr","rr"}
      [] e = "front" -> s \ {"fl","fr"}
      [] e = "short" -> s
      [] e = "timeout" -> {}

Power(s,e) ==
    CASE e = "reset" -> Model.initial
      [] e \in {"drive","regen"} -> [age |-> 0, regen |-> e = "regen"]
      [] e = "minute" -> [s EXCEPT !.age = @ + 1]
      [] OTHER -> s

Step(s,e) ==
    CASE Domain = "Preview" -> Preview(s,e)
      [] Domain = "Prefetch" -> Prefetch(s,e)
      [] Domain = "Corners" -> Corners(s,e)
      [] Domain = "Power" -> Power(s,e)
      [] Domain \in {"Window","Roof"} -> Opening(s,e)
      [] Domain = "Frames" -> Frames(s,e)
      [] Domain = "Camera" -> Camera(s,e)
      [] Domain = "Weather" -> Weather(s,e)
      [] Domain = "Editor" -> Editor(s,e)
      [] Domain = "TripLoad" -> TripLoad(s,e)
      [] Domain = "Climate" -> Climate(s,e)
      [] Domain = "Pacing" -> Pacing(s,e)
      [] Domain = "Rail" -> Rail(s,e)
      [] Domain = "Setup" -> Setup(s,e)
      [] Domain = "Queue" -> Queue(s,e)
      [] Domain = "Session" -> Session(s,e)
      [] Domain = "Guidance" -> Guidance(s,e)
      [] Domain = "Closure" -> Closure(s,e)
      [] Domain = "Trip" -> Trip(s,e)
      [] Domain = "Restore" -> Restore(s,e)
      [] Domain = "Import" -> Import(s,e)
      [] Domain = "Playback" -> Playback(s,e)

Expected(s) ==
    CASE Domain = "Preview" -> <<Bit(s.remaining > 0), IF s.visible THEN 2500 * s.remaining ELSE 0>>
      [] Domain = "Prefetch" -> <<s.discarded, s.delivered>>
      [] Domain = "Corners" -> <<Bit("fl" \in s),Bit("fr" \in s),Bit("rl" \in s),Bit("rr" \in s),Bit(s # {})>>
      [] Domain = "Power" -> <<Bit(s.age < 2),Bit(s.age < 2 /\ s.regen),Bit(s.age < 2 /\ ~s.regen)>>
      [] Domain \in {"Window","Roof"} -> <<s.target, IF s.pending THEN s.target + 1 ELSE 0>>
      [] Domain = "Frames" -> <<s.first, s.second, Bit(s.first = 2), Bit(s.first = 3)>>
      [] Domain = "Camera" -> <<Bit(s.held),Bit(s.restore),Bit(s.cycle)>>
      [] Domain = "Weather" -> <<Bit(s.air > 0),Bit(s.sky > 0),Bit(s.sky > 0),Expiry(s)>>
      [] Domain = "Editor" -> <<s.result>>
      [] Domain = "TripLoad" -> <<s.result>>
      [] Domain = "Climate" -> <<Bit(s.show)>>
      [] Domain = "Pacing" -> <<Bit(s.delayed)>>
      [] Domain = "Rail" -> <<Bit(s.action)>>
      [] Domain = "Setup" -> <<Bit(s.pending), s.accepted>>
      [] Domain = "Queue" -> <<s.posted, s.sent>>
      [] Domain = "Session" -> <<s.posted, s.sent, Encode(0,s.queue)>>
      [] Domain = "Guidance" -> <<Bit(s.open),s.parked,s.starts,s.ends>>
      [] Domain = "Closure" -> <<s.kept,s.discarded,s.kept+s.discarded+1>>
      [] Domain = "Trip" -> <<Bit(s.mode # "closed"), s.started, s.ended>>
      [] Domain = "Restore" -> <<Bit(s.owner = "a"), Bit(s.owner = "b")>>
      [] Domain = "Import" -> <<Bit(s.owner # ""), s.active, s.stored>>
      [] Domain = "Playback" -> <<s.position>>

Init == history = <<>> /\ state = Model.initial
Next == IF Len(history) = Model.depth THEN UNCHANGED <<history,state>>
        ELSE \E e \in Model.alphabet :
             /\ history' = Append(history,e)
             /\ state' = Step(state,e)

Matches ==
    LET actual == Observe(Domain,history)
        wanted == Expected(state)
    IN IF actual = wanted THEN TRUE ELSE Print([expected |-> wanted, observed |-> actual], FALSE)
=========================================================================
