# B3 — Importowany BOM nie dziedziczy properties

`app/pom.xml` importuje lokalny BOM, który definiuje własne `a.version=1.1.0`
oraz zarządza biblioteką `library` przez `${a.version}`. Aplikacja definiuje
lokalne `a.version=1.0.0` i używa go w lokalnym `dependencyManagement`.
Property z BOM-u nie jest dziedziczone przez aplikację; BOM dostarcza tylko
zarządzanie zależnością.

Raport SCA jest pusty. Przypadek sprawdza `OverrideReview`: powinien powstać
wyłącznie `REMOVE_DEPENDENCY_MANAGEMENT` dla aplikacji, a BOM i lokalne
property pozostają niezmienione.
