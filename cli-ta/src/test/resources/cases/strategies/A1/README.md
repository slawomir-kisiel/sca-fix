# A1 — lokalna wersja zastąpiona przez lokalny dependencyManagement

Fixture sprawdza `REMOVE_VERSION` dla bezpośredniej zależności.

Projekt `scafixfixture.a1:app:1.0.0` ma:

- bezpośrednią zależność `scafixfixture.a1:library:1.0.0`;
- lokalny `dependencyManagement` dla tej samej biblioteki w wersji `1.1.0`.

Oczekiwany jest jeden PlanItem `REMOVE_VERSION`. Po `apply` lokalny element
`<version>` dependency powinien zostać usunięty, a effective-POM powinien
rozwiązać wersję `1.1.0` z lokalnego managementu.
