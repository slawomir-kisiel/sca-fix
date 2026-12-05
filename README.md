# SCA-fix-tool

SCA-fix-tool analizuje podatne zależności w projektach Maven i .NET oraz przygotowuje kontrolowany plan zmian w plikach źródłowych. Łączy dane o podatnościach z raportu SCA z grafem zależności, ustala źródło wersji i proponuje odpowiednią aktualizację. Zmiany można najpierw przejrzeć, a ich zastosowanie uruchomić jawnie.

Narzędzie nie zastępuje skanera podatności. Raport OWASP Dependency-Check lub innego obsługiwanego źródła dostarcza informacji o podatnościach, a SCA-fix-tool odpowiada za analizę zależności i przygotowanie zmian.

## Wymagania

- JDK 21 lub nowszy zgodny z ustawieniem projektu;
- Maven 3.x dla platformy Maven albo .NET SDK dla platformy .NET;
- Git dostępny w `PATH`;
- połączenie z repozytoriami Maven dla budowania i pobierania zależności.

Do testów akceptacyjnych CLI wymagane są również działające polecenia `git` i `mvn`. Fixture’y testowe korzystają z lokalnych, izolowanych repozytoriów Maven.

## Moduły

- **`core`** — logika domenowa i pipeline: workspace, analiza Maven/.NET/Git, raporty, korelacja podatności, planowanie oraz stosowanie planu.
- **`cli`** — samodzielne narzędzie wiersza poleceń. Podręcznik z pełnym opisem komend, parametrów i przykładów znajduje się w [`cli/README.md`](cli/README.md).
- **`maven-plugin`** — moduł adaptera Maven z deklaracjami celów `sca-fix:scan` i `sca-fix:apply`. Integracja celów z wykonaniem pipeline’u nie jest jeszcze skonfigurowana, więc moduł jest obecnie szkieletem i nie należy traktować go jako gotowego interfejsu do uruchamiania analizy.
- **`cli-ta`** — testy akceptacyjne uruchamiające rzeczywisty CLI na fixture’ach z POM-ami, raportami i oczekiwanymi planami. Są domyślnie pomijane w standardowym buildzie.

Moduł `ui-backend` nie jest obecnie włączony do głównego builda Maven.

## Budowanie

W katalogu głównym repozytorium:

```shell
mvn clean package
```

Uruchamia kompilację i testy modułów włączonych do reaktora. Testy `cli-ta` są pomijane domyślnie.

Aby zbudować sam CLI wraz z wymaganym modułem `core`:

```shell
mvn -pl cli -am package
```

Wynikowy, samodzielny JAR znajduje się w `cli/target/` i ma nazwę `sca-fix-cli-<wersja>-all.jar`.

## Testy

Standardowy zestaw testów jednostkowych i modułowych:

```shell
mvn test
```

Pełne testy akceptacyjne CLI — wykonywane na żądanie, ponieważ uruchamiają Maven, Git i cały pipeline:

Przed pierwszym uruchomieniem testów `cli-ta` przygotuj lokalny effective POM dla fixture’u `external-parent` (polecenie uruchom z katalogu głównego repozytorium w PowerShellu):

```powershell
mvn -N -f cli-ta/src/test/resources/cases/external-parent/repository/pom.xml `
  org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom `
  -Dverbose "-Doutput=$((Get-Location).Path)\target\cli-ta-prewarm.xml"
```

Następnie uruchom testy akceptacyjne:

```shell
mvn -pl cli-ta -am test -DskipCliTa=false
```

Testy i fixture’y planowania znajdują się w `cli-ta/src/test/`. Zbiorczy indeks przypadków z macierzą strategii opisuje [`cli-ta/src/test/resources/cases/strategies/README.md`](cli-ta/src/test/resources/cases/strategies/README.md). Szczegóły oczekiwanego zachowania strategii opisuje [`strategies.md`](strategies.md).

## Instalacja w lokalnym repozytorium Maven

Instalacja CLI wraz z modułem `core`:

```shell
mvn -pl cli -am install
```

Instalacja modułu Maven Plugin wraz z `core` (na potrzeby dalszego developmentu):

```shell
mvn -pl maven-plugin -am install
```

Moduł deklaruje cele `scan` i `apply`, ale ich uruchomienie obecnie kończy się komunikatem `MAVEN_PIPELINE_NOT_CONFIGURED`. Do wykonywania analizy i stosowania planów używaj samodzielnego CLI. Opcje CLI opisuje [`cli/README.md`](cli/README.md).

## Przykłady użycia CLI

Skan lokalnego repozytorium z istniejącym raportem JSON:

```shell
java -jar cli/target/sca-fix-cli-0.2.0-all.jar scan --repository ./my-project --report-source file --report-input ./dependency-check-report.json
```

Skan wraz z wygenerowaniem raportu OWASP i szczegółowym logowaniem:

```shell
java -jar cli/target/sca-fix-cli-0.2.0-all.jar scan --repository ./my-project --report-source owasp --verbose
```

Opcje takie jak klucz NVD, filtrowanie projektów, kontynuowanie workspace’u, strategie planowania i stosowanie planu opisano w [podręczniku CLI](cli/README.md).

## Dokumentacja

- [Podręcznik CLI](cli/README.md) — komendy, wszystkie opcje, konfiguracja JSON i przykłady.
- [Macierz strategii planowania](strategies.md) — reguły wyboru strategii i przykłady POM-ów.
- [Indeks fixture’ów planowania](cli-ta/src/test/resources/cases/strategies/README.md) — macierz przypadków akceptacyjnych i odnośniki do ich dokumentacji.
- [Informacje o wydaniach](RELEASE_NOTES.md).
