# B1 — Lokalne property i lokalny dependency management

`app/pom.xml` definiuje lokalne `a.version` i używa go wyłącznie w lokalnym
`dependencyManagement`. Nie istnieje takie samo property w parent/BOM-ie.

Oczekiwany jest pusty plan bez warningów i błędów. Raport SCA jest celowo
pusty, aby przypadek sprawdzał wyłącznie `override-review`.
