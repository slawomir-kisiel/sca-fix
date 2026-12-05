# sca-fix-cli(1)

## NAZWA

**sca-fix-cli** — analizuje repozytoria Maven lub .NET i raport podatności, przygotowuje plan aktualizacji zależności oraz opcjonalnie stosuje go w repozytorium.

## SKŁADNIA

```text
sca-fix-cli <komenda> [opcje]

sca-fix-cli scan [--continue ID | --restart ID] [opcje]
sca-fix-cli upgrade [opcje]
sca-fix-cli override-review [opcje]
sca-fix-cli apply (--plan PLIK | --workspace ID) [opcje]
```

Opcje można podawać w postaci `--opcja wartość` albo `--opcja=wartość`. Listy wartości rozdziela się przecinkami. Ścieżki ze spacjami należy ująć w cudzysłowy odpowiednie dla używanej powłoki.

## OPIS

CLI prowadzi operację przez etapy pipeline’u zapisane w workspace. `scan` wykrywa projekty, analizuje zależności, wczytuje lub generuje raport, koreluje podatności i buduje plan. Platforma jest wybierana przez `--platform`; brak parametru oznacza Maven. Dla .NET pipeline korzysta z plików `*.csproj`, `project.assets.json`, central package management i feedów NuGet. `override-review` pozostaje operacją Maven. `apply` stosuje wcześniej zapisany plan albo plan z workspace.

Podczas planowania wersji CLI uwzględnia repozytoria Maven z effective POM-u projektu,
który deklaruje zewnętrznego parenta, a także globalne repozytoria domyślne. Dzięki temu
wersje parentów mogą być wyszukiwane również w prywatnych feedach zdefiniowanych w projekcie.

Program wymaga Javy oraz dostępnego polecenia Git. Platforma Maven wymaga także Maven; platforma .NET wymaga SDK `dotnet` do restore/build/test. Dla źródła raportu `owasp` wymagany jest dostęp sieciowy do odpowiednich feedów i usług używanych przez OWASP Dependency-Check.

## KOMENDY

### `scan`

Nowa analiza repozytorium i raportu. Wymaga `--report-source`. Dla źródła `file` wymagany jest także `--report-input`; źródło `owasp` uruchamia plugin Dependency-Check i tworzy raport w workspace.

### `override-review`

Uruchamia Discovery, analizę Maven i przegląd właściwości `cve-override.*` oraz powiązanych lokalnych properties. Nie przyjmuje `--report-source` ani `--report-input`.

### `upgrade`

Przygotowuje plan aktualizacji jawnie wersjonowanych deklaracji w źródłowych POM-ach zarządzanych projektów. Nie korzysta z raportu podatności. Zakres projektów można wskazać przez `--projects` lub alias `--properties`; plan jest zapisywany w workspace i stosowany osobnym poleceniem `apply`. Wspólne lokalne properties są aktualizowane jednym wpisem. Zewnętrzne parenty i importowane BOM-y wymagają symulacji effective POM-u; dopóki symulacja nie zaakceptuje takiej zmiany, plugin pomija ją i zapisuje warning.

```bash
sca-fix-cli upgrade --repository ./checkout --projects com.example:service --update-level MINOR
```

### `apply`

Stosuje istniejący plan. Wymaga dokładnie jednego źródła planu: `--plan` albo `--workspace`.

### Platforma .NET

Przykład skanu istniejącego checkoutu .NET z raportem OWASP Dependency-Check:

```shell
sca-fix-cli scan --platform DOTNET --repository ./eShop \
  --report-source file --report-input ./dependency-check-report.json
```

Dla `--report-source owasp` CLI uruchamia lokalne polecenie `dependency-check`
bezpośrednio na checkoutcie .NET. Generowane są raporty JSON i HTML, a do
importu używany jest `reports/owasp/dependency-check-report.json` w workspace.
Podczas skanowania wykluczane są katalogi `bin`, `obj`, `artifacts` i `.git`.
Klucz NVD można przekazać przez `--nvd-api-key` albo zmienną środowiskową
`NVD_API_KEY`.

```shell
sca-fix-cli scan --platform DOTNET --repository ./eShop \
  --report-source owasp --nvd-api-key "$env:NVD_API_KEY"
```

Pipeline .NET:

- uwzględnia wyłącznie śledzone pliki projektu i konfiguracji;
- odczytuje bezpośrednie i tranzytywne pakiety z `obj/project.assets.json`;
- rozpoznaje wersje w `PackageReference`, `Directory.Packages.props` i właściwościach MSBuild;
- korzysta z NuGet V3 flat-container oraz zapisuje rekomendacje w planie;
- wspiera źródła bezpośrednie i central package management jako odpowiednio `DIRECT_PACKAGE`,
  `CENTRAL_PACKAGE` lub `MSBUILD_PROPERTY`.

Wersje są wyszukiwane w feedach NuGet, a niedostępny feed jest czasowo blokowany po błędzie
połączenia. W środowisku wymagającym prywatnego feedu należy skonfigurować dostęp SDK/NuGet
oraz credential provider; CLI nie zapisuje haseł w workspace i nie zastępuje mechanizmu
uwierzytelniania NuGet.

Adapter NuGet nie planuje automatycznie rekordów `pkg:javascript`, rekordów opartych wyłącznie
na CPE ani pakietów tranzytywnych bez jednoznacznego, edytowalnego źródła wersji. Takie przypadki
pojawiają się jako warnings i nie blokują pozostałych pozycji.

`packages.lock.json` jest wykorzystywany jako artefakt weryfikacyjny po restore. Aktualizacja
lock file zależy od konfiguracji repozytorium i powinna być zatwierdzona razem z planem.
Przed `apply` warto wykonać restore, a po zastosowaniu planu uruchomić restore, build i testy.

## OPCJE

### Opcje wspólne

`--help`, `-h`
: Wyświetla pomoc.

`--version`
: Wyświetla wersję programu.

`--config PLIK.json`
: Wczytuje dodatkowe ustawienia z pliku JSON. Opcje przekazane bezpośrednio w CLI nadpisują wartości z tego pliku.

`--repository ŚCIEŻKA|URL`
: Lokalny checkout Git albo adres repozytorium do użycia przez operację. Przy pracy na istniejącym checkoutcie podaj ścieżkę do jego katalogu.

`--platform MAVEN|DOTNET`
: Wybiera platformę analizowaną przez pipeline. `MAVEN` jest wartością domyślną i zachowuje dotychczasowe działanie. Wartość jest zapisywana w `config.json` workspace'u i może być ustawiona jako `platform` w pliku konfiguracyjnym.

`--projects LISTA`
: Projekty Maven do uwzględnienia, podane jako lista `groupId:artifactId`, oddzielona przecinkami. Domyślnie `*`, czyli wszystkie wykryte projekty.

`--managed-external-projects LISTA`
: Lista zewnętrznych projektów Maven traktowanych jako zarządzane podczas planowania
  strategii parentów. Element ma postać `groupId:artifactId`; znak `*` może być użyty
  jako substring. Wartość jest listą rozdzielaną przecinkami i może być zapisana w JSON
  jako `managedExternalProjects`.

`--workspace-root KATALOG`
: Katalog przechowujący workspace’y. Domyślnie `target/scafix/workspaces`.

`--poms-root KATALOG`
: Współdzielony katalog cache POM-ów. Domyślnie `target/scafix/poms`.

`--ignore-local-changes`
: Pozwala kontynuować pracę, gdy checkout zawiera lokalne zmiany. Nie łączyć z pushowaniem.

`--no-ignore-local-changes`
: Jawnie wyłącza ignorowanie lokalnych zmian.

`--verbose`
: Wypisuje szczegółowe informacje, w tym polecenia zewnętrzne, ich wyjście i stack trace wyjątków.

`--result SUCCESS|UPGRADE`
: Określa sposób mapowania wyniku operacji na kod procesu. `SUCCESS` używa kodów
  standardowych, a `UPGRADE` sygnalizuje kodem `1`, że plan zawiera pozycje możliwe
  do zastosowania.

`--proxy-host HOST`, `--proxy-port PORT`
: Konfigurują proxy HTTP dla dostępu do repozytoriów Maven. Host i port muszą być podane razem; port musi należeć do zakresu 1–65535.

`--proxy-username UŻYTKOWNIK`, `--proxy-password HASŁO`
: Opcjonalne dane uwierzytelniające proxy. Hasło wymaga podania użytkownika. Preferuj plik konfiguracyjny lub bezpieczne zarządzanie sekretami zamiast umieszczania hasła w historii powłoki.

### Repozytoria Maven i poświadczenia

Globalnym repozytorium domyślnym jest Maven Central. Dodatkowe repozytoria są
odczytywane z effective POM-ów i są używane przy pobieraniu wersji zależności,
parentów oraz importowanych BOM-ów. Dla zewnętrznego parenta używane są repozytoria
z effective POM-u projektu, który tego parenta deklaruje, połączone z repozytoriami
globalnymi.

Poświadczenia repozytoriów są dopasowywane po `repositoryId`/`serverId` z pliku
Maven `settings.xml` (domyślnie `${user.home}/.m2/settings.xml`). Jawne poświadczenia
przekazane w konfiguracji repozytorium mają pierwszeństwo. Hasła zaszyfrowane w formacie
Maven `{...}` nie są odszyfrowywane przez CLI i powodują ostrzeżenie. Brak pliku
`settings.xml` nie jest błędem, jeśli repozytorium nie wymaga uwierzytelnienia.

### Opcje `scan`

`--report-source file|owasp`
: Wymagane. `file` wczytuje istniejący raport; `owasp` generuje raport przez `org.owasp:dependency-check-maven`.

`--report-input PLIK.json`
: Ścieżka wejściowego raportu dla `--report-source file`.

`--report-output PLIK.json`
: Opcja jest przyjmowana przez parser i konfigurację, ale bieżący pipeline nie używa jej do zmiany ścieżki raportu kanonicznego.

`--nvd-api-key KLUCZ`
: Klucz API NVD przekazywany do OWASP Dependency-Check. Można go zastąpić zmienną środowiskową `NVD_API_KEY`. Wartości klucza nie należy ujawniać w logach ani umieszczać w skryptach współdzielonych.

`--nvd-api-server-id ID`
: Identyfikator serwera/poświadczenia NVD Maven. Domyślnie `nvd`.

`--oss-index-server-id ID`
: Identyfikator serwera/poświadczenia OSS Index Maven. Domyślnie `ossindex`.

`--dependency-check-version WERSJA`
: Wersja pluginu OWASP Dependency-Check. Domyślnie `12.1.9`.

`--report-format FORMAT`
: Opcja jest przyjmowana przez parser i konfigurację, ale generowanie raportu obecnie używa formatu JSON niezależnie od tej wartości.

`--update-level MAJOR|MINOR|PATCH`
: Maksymalny poziom aktualizacji brany pod uwagę przy rekomendowaniu wersji. Domyślnie `MINOR`.

`--cve-override-update-level MAJOR|MINOR|PATCH`
: Poziom rekomendacji dla strategii `CVE_OVERRIDE`. Domyślnie `PATCH`. Jeśli nie ustawiono jawnie, wartość może być dziedziczona z `update-level` w konfiguracji.

`--custom-update-level LISTA`
: Nadpisuje `updateLevel` dla bibliotek pasujących do reguł
  `groupId:artifactId:level`, np. `org.springframework.boot:*:PATCH`. Znak `*`
  oznacza dowolny substring. Reguła bardziej szczegółowa wygrywa z ogólną.

`--cve-override-custom-update-level LISTA`
: Analogiczna lista reguł używana wyłącznie przy rekomendacjach
  `CVE_OVERRIDE`; przy braku dopasowania stosowany jest
  `cveOverrideUpdateLevel`.

`--update-level-pattern LISTA`
: Definiuje reguły `groupId:artifactId:regex` dopasowywane do całej wersji.
  Obie wersje muszą pasować przez `Matcher.matches()`, a grupy przechwytujące
  muszą mieć identyczne wartości. Pattern zastępuje `update-level` i jego
  regułę `customUpdateLevels` dla dopasowanej biblioteki; nie ma dodatkowego,
  wbudowanego dopasowania kwalifikatora po `-`.

`--cve-override-update-level-pattern LISTA`
: Analogiczne reguły używane wyłącznie dla rekomendacji `CVE_OVERRIDE`.

Kolejność wyboru poziomu aktualizacji dla biblioteki jest następująca:

1. `--update-level-pattern`, jeśli reguła pasuje do `groupId:artifactId`;
2. `--custom-update-level`, jeśli reguła pasuje do `groupId:artifactId`;
3. `--update-level` przekazany w CLI;
4. `updateLevel` z pliku wskazanego przez `--config`;
5. `updateLevel` z `workspace/config.json` przy `--continue`;
6. wartość domyślna `MINOR`.

Dla strategii `CVE_OVERRIDE` analogiczne reguły z prefiksem
`cve-override-` są rozpatrywane w pierwszej kolejności. Następnie używany jest
`cveOverrideUpdateLevel` z CLI, konfiguracji `--config`, konfiguracji workspace’u,
a na końcu `PATCH`. Dopasowanie przez pattern nie stosuje dodatkowej reguły
kwalifikatora wersji po znaku `-`; wymagane zachowanie należy opisać bezpośrednio
w wyrażeniu regularnym.


`--ambiguous-strategy STRATEGIA`
: Sposób wyboru wystąpień, gdy ta sama biblioteka ma wiele ścieżek. Obsługiwane wartości: `SKIP`, `COMMON_SOURCE`, `ALL`, `SHALLOWEST`, `PREFER_ROOT`, `PREFER_DIRECT`. Domyślnie `COMMON_SOURCE`.

`--parent-property-override-strategy PROJECT|DEEPEST_COMMON_PARENT`
: Miejsce zapisu `PARENT_PROPERTY_OVERRIDE`. `PROJECT` (domyślnie) zapisuje override w analizowanym projekcie. `DEEPEST_COMMON_PARENT` wybiera najgłębszy wspólny projekt zarządzany w repozytorium, uwzględniając relacje parent i importowane BOM-y.

`--version-info-ttl TTL`
: Czas przechowywania informacji o wersjach w cache, osobno dla release i snapshot. Przykład: `R1d,S10m` oznacza jeden dzień dla release i 10 minut dla snapshotów.

`--threads LICZBA`
: Maksymalna liczba projektów Maven analizowanych równolegle podczas generowania effective POM-ów i drzew zależności. Wartość musi być dodatnia; domyślnie `1`, co zachowuje wykonanie sekwencyjne.

`--override-review`
: Dodaje przegląd override’ów do zwykłego skanu.

`--apply`
: Po przygotowaniu planu stosuje go w ramach tego samego skanu. Przy tej opcji nie podaje się `--plan`; do `scan --apply` można także dodać `--commit` i `--push`.

`--disable-strategy LISTA`
: Wyłącza wskazane strategie podczas stosowania planu. Strategie podaje się po przecinku, np. `CVE_OVERRIDE,DIRECT_DEPENDENCY`. Dostępne tylko dla `apply` lub `scan --apply`.

`--skip LISTA`
: Pomija wskazane biblioteki przy stosowaniu planu. Reguły mogą wskazywać `groupId`, `groupId:artifactId` lub `groupId:artifactId:version`; wiele reguł rozdziela się przecinkami.

`--continue ID`
: Wznawia istniejący workspace i jego stan. Dostępne dla `scan`; wzajemnie wyklucza się z `--restart`. Jeśli workspace zawiera zapisany raport, a nie podano nowego źródła, CLI używa `report.json` z workspace.

`--restart ID`
: Tworzy nowy przebieg na podstawie wskazanego istniejącego workspace’u. Wzajemnie wyklucza się z `--continue`.

### Opcje `apply`

`--plan PLIK.json`
: Stosuje plan wskazany bezpośrednio przez plik.

`--workspace ID`
: Stosuje plan zapisany w workspace. Nie łączy się z `--plan`.

`--commit`
: Po zastosowaniu zmian tworzy commit.

`--push BRANCH`
: Wysyła commit na wskazaną gałąź. Wymaga `--commit`; nie można go łączyć z `--ignore-local-changes`.

Opcje `--repository`, `--config`, `--workspace-root`, `--poms-root`, `--verbose`, `--proxy-*`, `--disable-strategy` i `--skip` mogą być używane razem z `apply`, z zachowaniem ograniczeń opisanych powyżej.

### Przełączniki commit/push dla `scan`

`--commit` i `--push BRANCH` mogą być użyte z `scan --apply`, aby po automatycznym zastosowaniu planu utworzyć commit i wysłać go na branch. Push wymaga commita i jest blokowany, gdy ustawiono `--ignore-local-changes`.

## KONFIGURACJA JSON

Reguły poziomu aktualizacji można zapisać jako tablice `customUpdateLevels` oraz
`cveOverrideCustomUpdateLevels`, `updateLevelPatterns` oraz
`cveOverrideUpdateLevelPatterns`, np.:

```json
{
  "updateLevel": "MINOR",
  "customUpdateLevels": ["org.springframework.boot:*:PATCH"],
  "cveOverrideUpdateLevel": "PATCH",
  "cveOverrideCustomUpdateLevels": ["org.apache:*:PATCH"],
  "updateLevelPatterns": ["org.example:library:.*-line-(\\d+)-.*"],
  "cveOverrideUpdateLevelPatterns": ["org.example:library:.*-line-(\\d+)-.*"]
}
```

Plik `--config` jest obiektem JSON. Klucze mogą używać nazw CLI (`report-source`) albo nazw camelCase (`reportSource`). Obsługiwane są między innymi: `repository`, `projects`, `managedExternalProjects`, `reportSource`, `reportInput`, `reportOutput`, `updateLevel`, `cveOverrideUpdateLevel`, `customUpdateLevels`, `cveOverrideCustomUpdateLevels`, `updateLevelPatterns`, `cveOverrideUpdateLevelPatterns`, `ambiguousStrategy`, `parentPropertyOverrideStrategy`, `versionInfoTtl`, `threads`, `ignoreLocalChanges`, `overrideReview`, `workspaceRoot`, `pomsRoot`, `nvdApiKey`, `nvdApiServerId`, `ossIndexServerId`, `dependencyCheckVersion`, `reportFormat`, `proxyHost`, `proxyPort`, `proxyUsername`, `proxyPassword`, `disableStrategy`/`disabledStrategies` oraz `skipLibraries`. `reportOutput` i `reportFormat` są obecnie przyjmowane, ale pipeline ich nie stosuje: raport OWASP pozostaje JSON-em, a jego katalog i nazwa są wyznaczane przez workspace.

W konfiguracji JSON parametr ma nazwę `threads` i przyjmuje dodatnią liczbę całkowitą.

Przykład:

```json
{
  "repository": "C:/work/my-project",
  "projects": ["com.example:service"],
  "managedExternalProjects": ["org.springframework.boot:spring-boot-starter-parent"],
  "reportSource": "file",
  "reportInput": "C:/reports/dependency-check-report.json",
  "updateLevel": "MINOR",
  "parentPropertyOverrideStrategy": "PROJECT",
  "threads": 5
}
```

Kolejność pierwszeństwa ustawień: wartości domyślne, konfiguracja workspace’u, `--config`, a następnie opcje CLI. Dla ustawień proxy wartości z `settings.xml` Maven mogą być użyte jako źródło niższego priorytetu.

## PRZYKŁADY

### Skan z istniejącym raportem

```text
sca-fix-cli scan --repository ./checkout --report-source file --report-input ./dependency-check-report.json
```

Analizuje repozytorium i raport, po czym zapisuje wynik planowania w nowym workspace.

### Skan wybranych projektów z raportem OWASP

```text
sca-fix-cli scan --repository ./checkout --projects com.example:api,com.example:worker --report-source owasp --nvd-api-key "$env:NVD_API_KEY" --threads 5 --verbose
```

W PowerShellu zmienną środowiskową można ustawić wcześniej poleceniem `$env:NVD_API_KEY = '…'`, a następnie pominąć `--nvd-api-key`. Wygenerowany raport OWASP ma stałą nazwę `dependency-check-report.json` i jest zapisywany w katalogu wyjściowym workspace’u.

### Skan wraz z przeglądem override’ów

```text
sca-fix-cli scan --repository ./checkout --report-source file --report-input ./report.json --override-review --update-level MINOR --cve-override-update-level PATCH
```

Wykonuje standardowe planowanie oraz dodatkowy etap przeglądu override’ów. Wartości `update-level` i `cve-override-update-level` mogą określać różne poziomy aktualizacji.

### Kontynuacja lub ponowienie workspace’u

```text
sca-fix-cli scan --continue 20261129-120000
sca-fix-cli scan --restart 20261129-120000 --config ./scan-config.json
```

Pierwsze polecenie wznawia zapisany przebieg. Drugie rozpoczyna nowy przebieg z użyciem repozytorium i ustawień odziedziczonych z podanego workspace’u, z nadpisaniami z pliku konfiguracyjnego.

### Samodzielny przegląd override’ów

```text
sca-fix-cli override-review --repository ./checkout --projects com.example:service --verbose
```

Uruchamia analizę Maven i przegląd override’ów bez raportu podatności.

### Zastosowanie planu z workspace’u

```text
sca-fix-cli apply --workspace 20261129-120000
```

Stosuje plan zapisany w workspace, bez tworzenia commita.

### Zastosowanie z pominięciem strategii lub bibliotek

```text
sca-fix-cli apply --workspace 20261129-120000 --disable-strategy CVE_OVERRIDE --skip org.example:legacy-lib
```

Nie stosuje wpisów `CVE_OVERRIDE` i pomija zmiany dotyczące wskazanego artefaktu.

### Zastosowanie planu z pliku i commit

```text
sca-fix-cli apply --repository ./checkout --plan ./plan.json --commit
```

Plan jest czytany z pliku, zmiany są nakładane, a następnie zapisywane w commicie.

### Commit i push po automatycznym zastosowaniu

```text
sca-fix-cli scan --repository ./checkout --report-source file --report-input ./report.json --apply --commit --push security-updates
```

Po skanowaniu CLI stosuje plan, tworzy commit i wysyła go na branch `security-updates`. Push wymaga czystego checkoutu i nie może być łączony z `--ignore-local-changes`.

## KODY ZAKOŃCZENIA

`0`
: Operacja zakończyła się poprawnie albo wyświetlono pomoc/w wersję.

`2`
: Błąd konfiguracji, walidacji albo niepowodzenie pipeline’u. Szczegółowy powód jest wypisywany na stderr; `--verbose` dodaje stack trace.

## PLIKI I KATALOGI

- `target/scafix/workspaces` — domyślny katalog workspace’ów.
- `target/scafix/poms` — domyślny współdzielony cache POM-ów.
- Wygenerowany raport OWASP — `reports/owasp/dependency-check-report.json` wewnątrz workspace’u.

## ZOBACZ TAKŻE

[`../README.md`](../README.md), [`../RELEASE_NOTES.md`](../RELEASE_NOTES.md)

## INTERPRETACJA KODU WYJŚCIA

Opcja `--result SUCCESS|UPGRADE` jest dostępna dla `scan`, `upgrade` oraz
`override-review`. Domyślny tryb `SUCCESS` zachowuje standardowe kody: `0` oznacza
brak ostrzeżeń i błędów, `1` ostrzeżenia bez błędów, a `2` błąd.

Tryb `UPGRADE` sprawdza zapisany `plan.json`: zwraca `0`, jeśli brak w nim pozycji
`PLANNED` lub `APPLIED`, `1`, jeśli taka pozycja istnieje, oraz `2` przy błędzie
pipeline'u albo braku możliwości odczytania planu. Findings `SKIPPED` i `FAILED`
nie oznaczają dostępnej aktualizacji. Ten tryb zmienia wyłącznie kod procesu;
status workspace, plan, ostrzeżenia i błędy pozostają takie same.

Przykłady użycia w skryptach:

```text
sca-fix-cli scan --repository ./checkout --report-source file --report-input ./report.json --result UPGRADE
sca-fix-cli upgrade --repository ./checkout --result UPGRADE
sca-fix-cli override-review --repository ./checkout --result UPGRADE
```
