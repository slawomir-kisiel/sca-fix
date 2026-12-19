# A7 — Wersja dependency jest property

Dependency używa lokalnego `${a.version}`, a niezależny lokalny
`dependencyManagement` zawiera inną wersję biblioteki. Planowanie zmiany wersji
może wskazać strategię `PROPERTY`, ale mechanizm `REMOVE_VERSION` nie może
usunąć odwołania do property ani błędnie usunąć samego property.
