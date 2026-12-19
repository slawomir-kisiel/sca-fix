# B5 — Jedno property, różne polityki użyć

Jedno property jest używane przez biblioteki A, B i C. Dla B ustawiono
`PATCH`, podczas gdy globalny poziom i pozostałe biblioteki używają `MINOR`.
Odziedziczona zmiana minor nie przechodzi walidacji wszystkich użyć, więc
`REMOVE_PROPERTY` nie powinien powstać, a ostrzeżenie powinno wskazać B.
