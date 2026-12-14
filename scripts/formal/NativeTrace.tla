--------------------------- MODULE NativeTrace ---------------------------
\* Fail closed if the host adapter is missing.
Observe(domain, history) == CHOOSE x \in {} : TRUE
=========================================================================
