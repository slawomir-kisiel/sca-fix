# Jackson — wspólne property zależności

## Cel przypadku

Sprawdza planowanie aktualizacji, gdy wersja podatnej biblioteki i trzech pozostałych artefaktów Jacksona jest sterowana jednym property `jackson.version`. Maven rozwija wyrażenie property w effective POM, dlatego mechanizm musi ustalić wspólne źródło property na podstawie jego fizycznej deklaracji w źródłowym `pom.xml`.

## Uproszczona struktura POM

```text
jackson-app
└── properties: jackson.version = 2.20.1
    ├── jackson-databind       2.20.1  ← zgłoszona podatność
    ├── jackson-dataformat-yaml 2.20.1
    ├── jackson-datatype-jsr310 2.20.1
    └── jackson-jr-objects       2.20.1
```

## Artefakty

- [`repository/pom.xml`](repository/pom.xml) — projekt Maven i cztery zależności korzystające z tego samego property.
- [`report.json`](report.json) — raport z jedną podatną biblioteką `jackson-databind` w wersji `2.20.1`.
- [`configuration.json`](configuration.json) — ustawienia testu: poziom aktualizacji `MINOR` i strategia wystąpień `ALL`.
- [`versions-cache/`](versions-cache/) — deterministyczne cache wersji dla wszystkich czterech współdzielących property bibliotek; każde zawiera `2.20.1` oraz `2.23.0`.
- [`maven-repository/`](maven-repository/) — lokalne deskryptory POM artefaktów, dzięki którym rzeczywisty przebieg CLI działa offline.
- [`expected-plan.json`](expected-plan.json) — oczekiwany plan aktualizacji.

## Oczekiwany wynik

CLI ma wygenerować jeden element planu dla podatnego `jackson-databind`: strategia `PROPERTY`, property `jackson.version`, aktualna wersja `2.20.1` i cel `2.23.0`. `affectedLibraries` musi zawierać wszystkie cztery biblioteki, a wersja `2.23.0` musi być dostępna w metadanych każdego z nich. Brak metadanych dla któregokolwiek z artefaktów nie może być potraktowany jak pusty zbiór wersji i skutkować fałszywym `NO_COMMON_SAFE_VERSION`.