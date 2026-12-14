--------------------------- MODULE FixAge ---------------------------
EXTENDS Integers, TLC, NativeTrace

(* One accurate GPS fix. Java receives a delivery age plus a receipt
   timestamp. The original capture time is the independent reference. *)
VARIABLES phase, captured, now, used
vars == <<phase,captured,now,used>>
Receipt == 100000
Init ==
    /\ phase = "waiting" /\ captured \in {Receipt, Receipt-5001}
    /\ now = Receipt /\ used = -1
Receive ==
    /\ phase = "waiting" /\ phase' = "delivered"
    /\ UNCHANGED <<captured,now,used>>
Sample ==
    /\ phase = "delivered" /\ phase' = "sampled"
    /\ now' \in {Receipt-60000, Receipt, Receipt+5000, Receipt+5001}
    /\ used' = Observe("Fix", <<ToString(captured), ToString(Receipt), ToString(now')>>)[1]
    /\ UNCHANGED captured
Next == Receive \/ Sample \/ (phase = "sampled" /\ UNCHANGED vars)
Spec == Init /\ [][Next]_vars

Safety ==
    /\ (phase = "sampled" => used \in {0,1})
    /\ (phase = "sampled" /\ captured = Receipt /\ now >= Receipt =>
        used = (IF now-Receipt <= 5000 THEN 1 ELSE 0))
NoNegativeAge == used = 1 => now >= Receipt
CallbackKeepsAge == (used = 1 /\ now >= Receipt) => now-captured <= 5000
=====================================================================
