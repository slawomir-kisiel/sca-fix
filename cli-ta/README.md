# Testy akceptacyjne CLI

Moduł `cli-ta` uruchamia pełne CLI na fixture'ach zawierających rzeczywiste pliki `pom.xml`, raporty
JSON, lokalne artefakty Maven i oczekiwany plan JSON. Testy wywołują `CliApplication`, generują
efektywne POM-y przez Maven, wykonują planowanie i porównują wynik z `expected-plan.json`.
Akceptacja uruchamia skan z `--result UPGRADE` i weryfikuje, że kod procesu wynosi `1` dokładnie
wtedy, gdy wynikowy plan zawiera pozycję `PLANNED` lub `APPLIED`; pozycje pominięte i odrzucone
nie są traktowane jako dostępna aktualizacja.

Uruchomienie wszystkich przypadków z katalogu głównego projektu:

```shell
mvn -pl cli-ta -am -DskipCliTa=false test
```

Uruchomienie pojedynczego przypadku lub całego zestawu:

```shell
mvn -pl cli-ta -am -DskipCliTa=false -DtestCase=strategies/BOM1 -Dtest=PlanningAcceptanceTest test
```

Przypadek BOM1 sprawdza aktualizację property importowanego BOM-u, tymczasową regenerację effective
POM-u oraz ponowne planowanie. Każdy przypadek ma `README.md` z uproszczonym układem POM-ów,
wykorzystywanymi artefaktami i przewidywanym wynikiem. Indeks i macierz strategii znajdują się w
[`src/test/resources/cases/strategies/README.md`](src/test/resources/cases/strategies/README.md).
