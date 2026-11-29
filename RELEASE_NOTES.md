# Informacje o wydaniach

## 0.2.0 - 2026-11-29

Zakres zmian: od wersji `0.1.3` do commita `4b0ff47`.

### Dodane funkcjonalności

- Dodano `--result SUCCESS|UPGRADE` dla komend `scan`, `upgrade` i
  `override-review`. Tryb `UPGRADE` mapuje obecność pozycji planu do zastosowania
  na kod procesu, a błąd pipeline'u lub odczytu planu zwraca kod `2`.
- Przebudowano etap planowania tak, aby wybierał strategię na podstawie źródła
  wersji zidentyfikowanego w Maven POM-ach, w tym pochodzenia property oraz
  deklaracji i zarządzania zależnościami.
- Dodano strategię `UPGRADE_PARENT`: plan może zaproponować aktualizację
  zewnętrznego parenta lub importowanego BOM-u, a następnie ponownie przeanalizować
  projekt i zaplanować pozostałe wymagane zmiany.
- Rozszerzono obsługę `UPGRADE_PARENT` o importowane BOM-y rozpoznawane na
  podstawie pochodzenia wersji w effective POM. Aktualizacja może zmienić lokalne
  property sterujące wersją importu albo samą wersję importu BOM-u.
- Dodano strategię `PARENT_PROPERTY_OVERRIDE` z wyborem miejsca zapisu przez
  `--parent-property-override-strategy`: `PROJECT` albo `DEEPEST_COMMON_PARENT`.
  Wspólne override’y są grupowane według grafu parentów i importowanych BOM-ów;
  rozłączne gałęzie mogą otrzymać osobne wpisy.
- Rozszerzono `override-review` o weryfikację powtarzających się lokalnych
  properties względem wartości dziedziczonych. Weryfikacja może kaskadowo usuwać
  lokalne definicje od projektu w górę łańcucha parentów, jeśli usunięcie nie
  obniża efektywnej wersji.
- Dodano w `cli-ta` pełne testy akceptacyjne uruchamiające faktyczny CLI na
  przypadkach z rzeczywistymi strukturami `pom.xml`, raportami JSON, lokalnymi
  repozytoriami Maven i oczekiwanym planem. Wersje oczekiwane mogą być opisane
  wyrażeniami regularnymi.
- Przygotowano przypadki testowe odpowiadające macierzy strategii oraz dokumentację
  README dla fixture’ów: opis celu, uproszczone struktury POM-ów, użyte artefakty
  i przewidywane wyniki.
- Rozszerzono Maven Plugin o osobne cele `scan`, `override-review`, `apply` i
  `help`. Cel `help` wyświetla tę samą pomoc co CLI.
- Dodano tryby Maven Plugin `normal`, `quiet` i `up-to-date`, w tym walidację
  statusu planu w CI oraz obsługę planu po zastosowaniu zmian.
- Udostępniono konfigurację CLI jako właściwości Maven `scaFix.*`, obejmującą
  między innymi parametry projektów, workspace, strategii, wątków, proxy i źródła
  raportu `file`/`owasp`. Klucz NVD może być przekazany przez właściwość albo
  zmienną środowiskową `NVD_API_KEY`.
- Dodano dokumentację użycia Maven Plugin, mapowanie parametrów i przykłady
  konfiguracji z linii poleceń oraz POM-u.

### Poprawione działanie

- Kandydaci do planu są budowani na podstawie pochodzenia wersji, dzięki czemu
  plan rozróżnia wersje literalne, properties lokalne i odziedziczone oraz
  zarządzanie przez `dependencyManagement`.
- Ujednolicono priorytet, grupowanie i ponowną analizę strategii po symulowanej
  aktualizacji parenta, aby wiele zmian mogło zostać zaplanowanych spójnie.
- Testy akceptacyjne planowania korzystają z izolowanych fixture’ów zamiast
  polegać na bieżących wersjach pobieranych z publicznych repozytoriów.
- Dodano fixture `BOM1` dla aktualizacji importowanego BOM-u, sprawdzający
  planowanie przez rzeczywiste uruchomienie CLI i porównanie z oczekiwanym planem.
- Maven Plugin korzysta ze wspólnego parsera konfiguracji i pipeline’u CLI, aby
  zachować wspólną walidację i nie duplikować logiki planowania.
- Dodano niezależną komendę CLI i goal Maven `upgrade`, które przygotowują plan
  ogólnych aktualizacji ze źródłowych deklaracji POM-ów bez raportu podatności.
  Wspólne lokalne properties są uzgadniane i planowane jako pojedyncza zmiana.
- Zmiany importowanych BOM-ów i zewnętrznych parentów są pomijane z odpowiednim
  warningiem do czasu obsługi symulacji effective POM-u dla komendy `upgrade`.
- Dodano testy mapowania konfiguracji Maven, polityki wyników dla trybów,
  rejestracji celów pluginu oraz zgodności outputu celu `help` z pomocą CLI.

## 0.1.3 - 2026-11-27

### Dodane funkcjonalności

- Dodano tabelę `Errors:` w podsumowaniu CLI, prezentującą etap, reason i
  szczegółowy komunikat błędu.
- Dodano etykietę `Plan:` nad tabelą planu.

### Poprawione działanie

- `override-review` pobiera informacje o wersjach wyłącznie dla bezpośrednich
  zależności prowadzących do bibliotek objętych właściwościami
  `cve-override.*`, zamiast dla wszystkich zależności projektu.
- Biblioteka objęta override'em nie jest traktowana jako zależność nadrzędna,
  jeśli sama występuje bezpośrednio w projekcie.
- Tabele warningów, błędów i planu zachowują poprawną szerokość, gdy `stage`
  jest puste.
- Renderer tabel obsługuje komunikaty wielowierszowe, znaki końca linii oraz
  długie komunikaty bez przerywania działania pipeline'u.
- Komunikaty błędów prezentowane w tabeli nie ujawniają kluczy NVD, haseł ani
  innych wartości sekretów.

### Testy

- Dodano test ograniczenia kandydatów `override-review` do właściwych
  bezpośrednich zależności.
- Dodano testy tabeli błędów, zawijania komunikatów, maskowania sekretów oraz
  obsługi błędów bez określonego etapu.

## 0.1.2 — 2026-11-26

Zakres zmian: od commita `79d0dd1eb030db45ca84d6ff40d833e33b7350e1` do `d1d38dbfbbe7b27fd96dfcf107697390159cfa22`.

### Dodane funkcjonalności

- Rozszerzono `override-review` o automatyczne wyszukiwanie bezpośrednich zależności prowadzących do biblioteki objętej override'em.
- Dla znalezionych bezpośrednich zależności obliczane są dostępne aktualizacje zgodnie z `update-level`.
- Wszystkie możliwe aktualizacje bezpośrednich zależności są stosowane tymczasowo jednocześnie przed wygenerowaniem jednego effective POM-u.
- Dostępne aktualizacje są dodawane do planu i zgłaszane jako warningi.
- Dodano obsługę `--report-source owasp`.
- Etap `REPORT` może wygenerować agregowany raport OWASP przez:

  ```text
  org.owasp:dependency-check-maven:12.1.9:aggregate
  ```

- Raport OWASP jest zapisywany w workspace jako `reports/owasp/dependency-check-report.json`, a następnie importowany do kanonicznego `report.json`.
- Dodano opcję `--nvd-api-key` oraz obsługę zmiennej środowiskowej `NVD_API_KEY`.
- Dodano szczegółowy tryb `--verbose`, który pokazuje polecenia, katalog roboczy, stdout, stderr, kod zakończenia i wyjątki.

### Poprawione działanie

- Planowanie aktualizacji korzysta z wersji zależności z lokalnego `dependencies/dependency` przed wersją z `dependencyManagement/dependency`.
- Wersja używana w rekomendacji i warningach odpowiada wersji wynikającej z lokalnej deklaracji zależności.
- Polecenia Maven dla raportu OWASP używają `-Dodc.outputDirectory` i oczekują stałej nazwy `dependency-check-report.json`.
- Raport agregowany jest uruchamiany bez `-N`, aby obejmował moduły projektu wielomodułowego.
- Wartość klucza NVD jest maskowana w logach verbose, logach Maven i komunikatach błędów.
- Przy braku klucza NVD zapisywana jest tylko informacja, że `nvdApiKey` nie został podany, co może spowolnić pobieranie danych z rejestru NVD.
- Podniesiono wersję projektu do `0.1.2` w głównym POM-ie, modułach oraz `ui-backend`.

### Testy

- Dodano i zaktualizowano testy dla rozszerzonego `override-review`.
- Dodano testy parsera CLI dla źródła `owasp` i opcji NVD.
- Dodano testy budowania polecenia Maven Dependency-Check, w tym agregacji, katalogu wyjściowego i maskowania klucza.
- Zweryfikowano moduły `core` i `cli`: 102 testy core oraz 27 testów CLI zakończyły się pomyślnie.

