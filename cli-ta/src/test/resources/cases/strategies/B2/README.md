# B2 — Lokalne property nadpisuje property parenta

`app/pom.xml` dziedziczy property `a.version` z parenta, ale deklaruje własną
wartość tej property i używa jej w lokalnym `dependencyManagement`.

Raport SCA jest pusty. Przypadek sprawdza wyłącznie `override-review`.
