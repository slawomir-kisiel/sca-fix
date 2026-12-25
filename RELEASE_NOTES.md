# Informacje o wydaniach

## 0.8.0 — 2026-12-25

### Nowy mechanizm planowania Maven

- Zastąpiono dotychczasowy planner transakcyjnym `TransactionalPlanningService`.
  Każda zaakceptowana zmiana pozostaje widoczna dla kolejnych decyzji, a nieudana
  próba jest wycofywana bez utraty wcześniejszych zmian.
- Dodano walidację każdej próby w Maven oraz rollback tylko nieudanej próby.
  Stan początkowy jest chroniony przez `.scafix-backup`, a kopie prób przez
  `.scafix-tmp`.
- Dodano fallback dla zależności odziedziczonych z parenta spoza repo: po
  wyczerpaniu dostępnych strategii możliwe jest utworzenie lokalnego
  `CVE_OVERRIDE` w dependency management.
- Uporządkowano obsługę zależności bezpośrednich, property, dependency management,
  parentów i importowanych BOM-ów. `PARENT_PROPERTY_OVERRIDE` domyślnie używa
  `DEEPEST_PARENT`; dostępna pozostaje także strategia `PROJECT`.
- Usunięto `DEEPEST_COMMON_PARENT` z publicznego wyboru strategii.

### Wspólny stan Maven i pipeline

- Dodano centralny `MavenProjectStateProvider` oraz cache effective POM-ów,
  modeli źródłowych i drzew zależności z selektywnym unieważnianiem.
- Zmiany parenta, BOM-u, property lub zwykłej zależności unieważniają zależne
  projekty tylko wtedy, gdy mogą na nie wpływać.
- Ujednolicono politykę wersji dla etapów pipeline’u przez
  `PipelineVersionPolicy`.
- Ustalono kolejność: planowanie raportowe, `UPDATE_ALL`, a następnie kolejne
  etapy pipeline’u. `UPDATE_ALL` działa na stanie przygotowanym przez planowanie
  podatności.
- Dodano logi postępu generowania effective POM-ów, drzew zależności i planowania
  wersji.

### Ostatnie usprawnienia planowania

- Rozszerzono `PlanItem` o rozróżnienie biblioteki faktycznie zmienianej
  (`artifact`), biblioteki podatnej (`vulnerableArtifact`) oraz bezpośredniego
  roota wprowadzającego zależność tranzytywną (`directRoot`). Dzięki temu plan
  zachowuje zarówno miejsce modyfikacji, jak i kontekst podatności.
- Ujednolicono obsługę podatności tranzytywnych: najpierw może zostać podjęta
  próba aktualizacji bezpośredniego roota, a po ponownym odczycie drzewa —
  aktualizacja samej biblioteki podatnej przez dostępne strategie lub
  `CVE_OVERRIDE`.
- `skipLibraries` jest stosowane również podczas planowania, w tym dla
  bezpośrednich rootów używanych jako fallback dla zależności tranzytywnych.
- Dodano `--folders`, `--skip-projects` i `--skip-folders` oraz odpowiadające
  ustawienia konfiguracyjne. Zakres projektów jest budowany najpierw z
  `--projects` i `--folders`, a następnie ograniczany przez oba filtry skip.
- Dodano `--version-match EXACT|IGNORE` oraz `--validate-change ALWAYS|NEVER`.
  Domyślnie walidacja techniczna pojedynczej zmiany jest wyłączona (`NEVER`),
  ale każda zaakceptowana zmiana nadal unieważnia dotknięty stan Maven i jego
  zależnych konsumentów.
- Usprawniono cache wersji: indeks wspólnych property jest ponownie używany,
  dopóki nie zmieni się fingerprint wejściowego stanu. Ładowanie metadanych
  wersji może działać równolegle, a cache effective POM-ów i drzew zależności
  jest odświeżany leniwie po unieważnieniu.
- Tabela planu prezentuje `Dependency / Property Name`; dla strategii
  `PROPERTY` i `PARENT_PROPERTY_OVERRIDE` prezentowana jest nazwa zmienianego
  property, ponieważ jedna zmiana może wpływać na wiele bibliotek.

### CLI, Maven Plugin i niezawodność

- Dodano `scan --repair`, które przywraca POM-y z pozostawionych kopii
  `.scafix-backup` i kontynuuje skan. Bez `--repair` wykrycie takich kopii
  zatrzymuje pipeline z komunikatem naprawczym.
- Ujednolicono parametry wersji, filtrów, odrzuceń i strategii między CLI,
  Maven Pluginem oraz kolejnymi etapami pipeline’u.
- Rozszerzono testy jednostkowe i akceptacyjne o przypadki parentów, BOM-ów,
  współdzielonych property, zależności tranzytywnych oraz fallbacku
  `CVE_OVERRIDE`.

## 0.7.0 — 2026-12-15

### Refaktoryzacja OverrideReview

- Zastąpiono dotychczasową obsługę `OverrideReview` jednolitą procedurą
  upraszczania lokalnych nadpisań w POM-ach.
- Dodano strategie `REMOVE_VERSION`, `REMOVE_DEPENDENCY_MANAGEMENT` oraz
  `REMOVE_PROPERTY`. Każda zmiana jest najpierw sprawdzana w kumulatywnym
  sandboxie Maven, a dopiero zaakceptowane zmiany trafiają do planu.
- Usunięto strategię `REMOVE_CVE_OVERRIDE`. Usuwanie override'ów CVE odbywa się
  teraz przez `REMOVE_DEPENDENCY_MANAGEMENT` i zależne `REMOVE_PROPERTY`.
- Dodano obsługę zależności z wersją literalną, wersją z property oraz
  zależności bezpośrednio zarządzanych przez `dependencyManagement` parenta lub
  importowany BOM.
- Po zaakceptowaniu usunięcia wpisu management przebudowywany jest indeks użyć
  property, dzięki czemu property jest usuwane dopiero wtedy, gdy nie jest już
  potrzebne żadnemu pozostałemu wpisowi.
- Dodano walidację, że po uproszczeniu effective POM zachowuje wersję równą lub
  nowszą dla wszystkich zależności korzystających z danego wpisu.
- Planowane operacje zawierają kolejność i zależności poprzedników, a `apply`
  ponownie weryfikuje hash POM-u, obecność elementu i wymagany stan poprzednich
  zmian.

### Polityka rekomendacji wersji

- Zmieniono wybór rekomendowanej wersji Maven: porównywane są pierwsze trzy
  człony `major.minor.patch`, natomiast kwalifikator i pozostałe człony nie są
  wymagane do identyczności.
- Kandydaci są przeglądani od końca kolejności z `maven-metadata.xml`; wybierany
  jest pierwszy kandydat spełniający `update-level`, patterny i reguły odrzucania.
  Gdy napotkana zostanie wersja bieżąca, wyszukiwanie kończy się.
- `--version-pattern` i `--cve-override-version-pattern` działają jako filtry
  kandydatów po ustaleniu poziomu aktualizacji, a nie jako zamiennik
  `--update-level` lub `--custom-update-level`.
- Dodano globalne i CVE-owe reguły odrzucania wersji przez
  `--reject-pattern` oraz `--cve-override-reject-pattern`.

### CLI, Maven Plugin i testy

- Ujednolicono konfigurację CLI i Maven Pluginu dla poziomów aktualizacji,
  patternów, reguł odrzucania oraz list pomijanych bibliotek.
- Rozszerzono komunikat commita o tabelę zastosowanych pozycji planu oraz
  obsługę `--commit-message-pattern`.
- Dodano i rozszerzono testy jednostkowe oraz fixture'y TA dla kaskadowego
  usuwania `dependencyManagement` i property, współdzielonych źródeł wersji,
  filtrów wersji i rekomendacji z kwalifikatorem.

## 0.6.0 — 2026-12-12

### Dodane funkcjonalności

- Dodano planowanie aktualizacji wszystkich kwalifikujących się bezpośrednich
  zależności, zewnętrznych parentów i importowanych BOM-ów przez
  `scan --update-all`. Tryb może działać bez raportu podatności, a z raportem
  wykonuje aktualizację ogólną przed zwykłym planowaniem CVE.
- Dodano tymczasową walidację zmian `UPDATE_ALL` w sandboxie, bez modyfikowania
  checkoutu podczas samego planowania. Przy `--apply` zmiany są wykonywane przed
  pozostałymi elementami planu.
- Dodano symulację aktualizacji bezpośrednich zależności oraz możliwość
  ponownego planowania `CVE_OVERRIDE`, gdy podbicie bezpośredniej zależności nie
  usuwa podatności.
- Rozszerzono planowanie i walidację strategii parent-property o wybór
  `DEEPEST_PARENT`, uwzględniający najgłębszego rodzica zarządzanego w bieżącym
  repozytorium.
- Ujednolicono mechanizm aktualizacji ogólnej pod nazwą `update`, pozostawiając
  `updateAll` jako opcję konfiguracji oraz `UPDATE_ALL` jako oznaczenie pozycji
  planu.
- Dodano bezpieczne publikowanie zmian na wskazanym branchu przez parametr
  `--branch` oraz `--push no-force|force|force-with-lease`. Tryb push automatycznie
  włącza `apply` i `commit`, a branch roboczy jest tworzony od bieżącego brancha,
  aktualizowany idempotentnie i po zakończeniu przywracany.
- Dodano obsługę tych samych ustawień w Maven Pluginu przez `scaFix.branch` oraz
  `scaFix.push`. W przypadku błędu pipeline próbuje wycofać zmiany i wrócić na
  branch bazowy, a wybór trybu push jest przekazywany bez ujawniania danych
  uwierzytelniających.

### Zmiany CLI i Maven Plugin

- Zmieniono parametr pomijania bibliotek z `--update-skip` na `--skip-libraries`.
  Obsługuje on wildcard `*` w `groupId`, `artifactId` i wersji. Trzeci element
  bez wildcardu oznacza wersję dokładną, a np. `3.*` oznacza wersje zaczynające
  się od `3.`. Odpowiednikiem w konfiguracji jest `skipLibraries`, a w Maven
  Pluginu `scaFix.skipLibraries`; poprzednie nazwy nie są już obsługiwane.
- Dodano parametr `--reject-pattern` oraz odpowiadającą mu konfigurację
  `rejectPatterns`, pozwalające odrzucać wersje pasujące do wyrażeń regularnych
  dla wskazanych współrzędnych biblioteki. Dodano również opcjonalny
  `--cve-override-reject-pattern` (`cveOverrideRejectPatterns`) dla dodatkowych
  reguł stosowanych przy strategii `CVE_OVERRIDE`.
- Parametry listowe są teraz scalane zamiast nadpisywane: wartości z workspace,
  pliku `--config` i CLI są łączone w tej kolejności, przycinane i deduplikowane.
  Dotyczy to `--projects`, `--disable-strategy`, `--skip-libraries`, reguł poziomów
  aktualizacji, patternów, reguł odrzucania oraz `--managed-external-projects`.
  W Maven Pluginie analogiczne właściwości `scaFix.*` uzupełniają wartości z
  konfiguracji. Jawne `--projects` zastępuje domyślny zakres `*`.
- Commit tworzony po zastosowaniu planu zawiera tabelę zastosowanych aktualizacji
  z kolumnami `Dependency`, `Current`, `Target`, `Project` i `Strategy`, bez
  redundantnej kolumny statusu.
- Dodano `--commit-message-pattern`, `commitMessagePattern` oraz
  `scaFix.commitMessagePattern`. Wzorzec obsługuje informacje o czasie,
  branchu, bazowym commicie oraz tabelę/listę zastosowanych pozycji planu.
- Poprawiono działanie `--version-pattern` oraz
  `--cve-override-version-pattern`: patterny są teraz wyłącznie filtrami
  kandydatów po zastosowaniu właściwego poziomu aktualizacji. Nie zastępują
  `--update-level`, `--custom-update-level` ani odpowiadających ustawień
  `CVE_OVERRIDE`; nadal mogą dodatkowo wymagać zgodności kwalifikatora lub jego
  fragmentu.
- Zmieniono nazwy parametrów filtrów wersji na `--version-pattern` oraz
  `--cve-override-version-pattern`. Odpowiadające klucze konfiguracji to
  `versionPatterns` i `cveOverrideVersionPatterns`; poprzednie nazwy nie są już
  obsługiwane.
- Przy rekomendacji `CVE_OVERRIDE` stosowane są oba filtry wersji: wspólny
  `--version-pattern` oraz dodatkowy `--cve-override-version-pattern`.

- Usunięto osobną komendę CLI `update-all` oraz osobny Maven goal `update-all`.
  Aktualizację ogólną uruchamia się przez `scan --update-all` albo:

  ```bash
  mvn sca-fix:scan -DscaFix.updateAll=true
  ```

- Rozszerzono parser konfiguracji, konfigurację workspace i pomoc CLI o obsługę
  `updateAll`, w tym wznowienie działania przez `scan --continue`.
- Zaktualizowano dokumentację CLI i Maven Plugin oraz usunięto nieaktualne
  przykłady samodzielnego polecenia `update-all`.

### Poprawione działanie

- Uporządkowano obsługę niejednoznacznych wystąpień i zachowano analizę
  wszystkich dopasowanych wystąpień przy strategii `ALL`.
- Poprawiono grupowanie i deduplikację zmian współdzielonych properties oraz
  obsługę źródeł wersji w planowaniu parentów i zależności bezpośrednich.
- Zaktualizowano testy akceptacyjne CLI dla głębokiego parenta, wspólnego źródła
  property oraz planowania `UPDATE_ALL`.

### Testy

- Zweryfikowano moduły `core`, `cli` i `maven-plugin`:
  220 testów core, 62 testy CLI i 12 testów Maven Plugin zakończyły się
  pomyślnie.

## 0.5.0 — 2026-12-05

### Dodane funkcjonalności

- Dodano obsługę platformy .NET jako drugiego środowiska pipeline'u CLI.
- Dodano discovery projektów na podstawie plików `*.csproj`, konfiguracji
  MSBuild oraz centralnego zarządzania pakietami przez `Directory.Packages.props`.
- Dodano parser `project.assets.json` i graf zależności NuGet, korelację raportu
  OWASP z pakietami NuGet oraz klienta NuGet V3 z cache'em wersji.
- Dodano rekomendowanie wersji NuGet zgodnie z poziomem `MAJOR`, `MINOR` i
  `PATCH`, edycję `csproj`/props oraz strategie lokalizacji zmiany.
- Dodano restore po zastosowaniu zmian, obsługę lock file oraz walidację
  restore/build/test dla projektów .NET.
- Dodano generowanie raportu OWASP Dependency-Check dla .NET z wykluczeniem
  katalogów `bin`, `obj`, `artifacts` i `.git` oraz obsługę raportów JSON/HTML.
- Dodano dokumentację `README.Net.md`, koncepcję wsparcia .NET, fixture'y oraz
  test akceptacyjny projektu eShop.

### Poprawione działanie

- Pipeline, model raportu i mechanizmy planowania zostały rozszerzone tak, aby
  platforma .NET korzystała ze wspólnego kontraktu CLI/core, przy zachowaniu
  dotychczasowego przepływu Maven.
- Poprawiono obsługę wyboru projektów i zakresu analizy dla wieloprojektowych
  repozytoriów .NET.
- Uzupełniono weryfikację zmian o kontrolę wyniku restore oraz blokowanie zmian,
  których nie można potwierdzić po aktualizacji.

### Testy

- Dodano testy jednostkowe discovery, parsera projektów, ewaluacji MSBuild,
  grafu NuGet, klienta wersji, korelacji, rekomendacji, edytora i walidacji.
- Dodano lokalne fixture'y NuGet oraz test akceptacyjny dla scenariusza eShop.

## 0.4.3 — 2026-12-04

### Poprawione działanie

- Poprawiono wykrywanie konfliktu współdzielonego property: konflikt jest
  zgłaszany na podstawie różnych `versionLocation`, a nie tylko dlatego, że ta
  sama property występuje przy różnych artefaktach.
- Uporządkowano obsługę źródeł wersji oraz kontekstu projektu przy planowaniu
  parentów zewnętrznych, w tym przypadki `UPGRADE_EXT_PARENT`.
- Poprawiono konfigurację CLI i Maven Pluginu: zapis oraz odczyt konfiguracji,
  prezentację rozstrzygniętych parametrów i logowanie bez ujawniania sekretów.
- Rozszerzono indeksowanie kontekstu wersji, aby ograniczyć wielokrotne
  przetwarzanie tych samych bibliotek i poprawić deduplikację planu.

### Testy i dokumentacja

- Dodano regresyjne fixture'y dla wspólnego źródła property, konfliktów źródeł
  wersji oraz zewnętrznego parenta.
- Uzupełniono dokumentację CLI i opis scenariuszy akceptacyjnych.

## 0.4.0 — 2026-12-03

### Dodane funkcjonalności

- Dodano reguły wzorców zgodności wersji przez `--update-level-pattern` oraz
  `--cve-override-update-level-pattern`. Reguły obsługują wildcardy dla
  współrzędnych Maven i wyrażenia regularne dla pełnej wersji, włącznie z
  kwalifikatorem.
- Dodano konfigurację wzorców w CLI, pliku JSON, workspace oraz Maven Pluginu.
  Dla zwykłego planowania i `CVE_OVERRIDE` obowiązują niezależne reguły oraz
  niezależne poziomy aktualizacji.
- Dodano obsługę zarządzanych projektów zewnętrznych przez
  `--managed-external-projects` i `managedExternalProjects`.
- Rozszerzono graf parentów o wspólną strukturę parentów i importowanych BOM-ów,
  wraz z informacją o przodkach i granicy repozytorium.
- Dodano strategię `UPGRADE_EXT_PARENT` dla podatności dostarczanych przez
  zarządzany zewnętrzny parent lub dalszy łańcuch parent/BOM.
- Ustalono kolejność strategii: `UPGRADE_PARENT`, następnie
  `UPGRADE_EXT_PARENT`, a na końcu `CVE_OVERRIDE`.
- Dodano uwierzytelnianie prywatnych repozytoriów Maven na podstawie wpisów
  `<server>` w `${user.home}/.m2/settings.xml`. Credentials są dopasowywane po
  `server.id` i przekazywane do pobierania `maven-metadata.xml`.
- Rozszerzono cache wersji o bezpieczne wykorzystanie credentials bez
  zapisywania haseł w cache, workspace ani logach.

### Poprawione działanie

- Poprawiono rozpoznawanie strategii aktualizacji na granicy lokalnego repozytorium
  i zewnętrznego parenta.
- Zapewniono, że nowsza wersja zewnętrznego parenta jest obsługiwana jako
  `UPGRADE_PARENT`, a `UPGRADE_EXT_PARENT` pozostaje wariantem informacyjnym,
  gdy nie ma dostępnej wersji docelowej.
- Poprawiono parser źródłowych POM-ów po migracji do JDK 17, przywracając
  prawidłowe usuwanie elementów z `Deque`.
- Usunięto zależność kodu od metod list dostępnych dopiero w nowszych wersjach
  JDK i dostosowano konfigurację projektu do JDK 17.
- Odczyt błędnego lub nieobecnego `settings.xml` nie przerywa obsługi
  repozytoriów publicznych; nieobsługiwane zaszyfrowane hasła są raportowane jako
  ostrzeżenia bez ich ujawniania.

### Testy i dokumentacja

- Dodano testy reguł wzorców wersji, grafu parentów, zarządzanych projektów
  zewnętrznych oraz priorytetu `UPGRADE_PARENT` nad `UPGRADE_EXT_PARENT`.
- Dodano testy odczytu credentials z `settings.xml`, dopasowania po identyfikatorze,
  priorytetu jawnych danych, błędnego XML, zaszyfrowanych haseł i przekazania
  danych do klienta metadanych.
- Zweryfikowano moduł `core`: 171 testów zakończyło się pomyślnie.

## 0.3.0 — 2026-12-01

### Dodane funkcjonalności

- Dodano konfigurowalne poziomy aktualizacji dla poszczególnych bibliotek przez
  `--custom-update-level` oraz `customUpdateLevels`. Reguły obsługują pełne
  współrzędne, wildcardy substringowe, priorytet reguł i niezależne poziomy dla
  `CVE_OVERRIDE`.
- Udostępniono te same ustawienia w Maven Pluginu przez właściwości
  `scaFix.customUpdateLevels` i `scaFix.cveOverrideCustomUpdateLevels`.
- Dodano rekurencyjną analizę łańcucha parentów Maven oraz planowanie strategii
  `UPGRADE_PARENT` dla podatności dostarczanych przez dalszych parentów.
- Dodano korelację podatności z pełnym grafem parentów, obsługę parentów bez
  lokalnych źródeł, cache oraz ochronę poprzedniej poprawnej struktury przy
  nieudanej analizie.
- Dodano scenariusz akceptacyjny CLI dla wielopoziomowego łańcucha parentów,
  w tym fixture z parentem zarządzającym zależnością podatną.
- Dodano import dodatkowego formatu Checkmarx SCA z pliku `sca-report.json`.
  Obsługiwane są mieszane raporty zawierające SCA i SAST, przy czym do raportu
  kanonicznego trafiają wyłącznie rekordy SCA typu `Vulnerability`.

### Poprawione działanie

- Rozszerzono mapowanie raportów Checkmarx o fallbacki identyfikatora pakietu i
  CVE, rekomendowane wersje, referencje oraz agregację bibliotek i podatności.
- Dla raportów Checkmarx agregowane są unikalne CVE i referencje, a dla
  biblioteki zachowywane są najwyższe severity i CVSS.
- Niepoprawne współrzędne Maven oraz rekordy bez identyfikatora CVE są pomijane
  z jednoznacznymi ostrzeżeniami zawierającymi dane wejściowe.
- Rozszerzono konfigurację pipeline'u i workspace o reguły poziomów aktualizacji
  oraz zachowano zgodność konfiguracji CLI i Maven Pluginu.

### Testy i dokumentacja

- Dodano testy jednostkowe dla reguł poziomów aktualizacji, analizy parentów,
  importu nowego formatu Checkmarx oraz regresji istniejących adapterów.
- Uzupełniono dokumentację zadań CLI, refaktoryzacji oraz scenariuszy
  akceptacyjnych.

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

