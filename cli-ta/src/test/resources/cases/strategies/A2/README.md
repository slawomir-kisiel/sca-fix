# A2 — Lokalna wersja zarządzana przez parent

Fixture sprawdza, że lokalna wersja zależności w `app/pom.xml` może zostać
usunięta, gdy ta sama biblioteka jest zarządzana przez bezpośredni parent.

Plan nie może modyfikować `parent/pom.xml`. Apply powinien usunąć tylko element
`<version>` z deklaracji zależności w `app/pom.xml`.
