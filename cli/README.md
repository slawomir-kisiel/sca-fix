# sca-fix-cli(1)

## NAZWA

**sca-fix-cli** — analizuje repozytoria Maven lub .NET i raport podatności, przygotowuje plan aktualizacji zależności oraz opcjonalnie stosuje go w repozytorium.

## SKŁADNIA

```text
sca-fix-cli <komenda> [opcje]

sca-fix-cli scan [--continue ID | --restart ID] [--repair] [opcje]
sca-fix-cli override-review [opcje]
sca-fix-cli apply (--plan PLIK | --workspace ID) [opcje]
```

Opcje można podawać w postaci `--opcja wartość` albo `--opcja=wartość`. Listy wartości rozdziela się przecinkami. Ścieżki ze spacjami należy ująć w cudzysłowy odpowiednie dla używanej powłoki.

## OPIS

CLI prowadzi operację przez etapy pipeline’u zapisane w workspace. W wersji 0.8.0
planowanie Maven działa transakcyjnie: każda zaakceptowana zmiana jest od razu
widoczna dla kolejnych decyzji, a nieudana próba jest wycofywana bez utraty
wcześniejszych zmian. `scan` wykrywa projekty, analizuje zależności, wczytuje lub
generuje raport, koreluje podatności i buduje plan. Platforma jest wybierana przez
`--platform`; brak parametru oznacza Maven. Dla .NET pipeline korzysta z plików
`*.csproj`, `project.assets.json`, central package management i feedów NuGet.
`override-review` pozostaje operacją Maven. `apply` stosuje wcześniej zapisany
plan albo plan z workspace.

Podczas planowania wersji CLI uwzględnia repozytoria Maven z effective POM-u projektu,
który deklaruje zewnętrznego parenta, a także globalne repozytoria domyślne. Dzięki temu
wersje parentów mogą być wyszukiwane również w prywatnych feedach zdefiniowanych w projekcie.

Planowanie zależności tranzytywnych pracuje na zapisanym bezpośrednim roocie oraz
bieżącym dependency tree projektu. Najpierw może zostać zaktualizowany root
wprowadzający podatność, a po ponownym odczycie drzewa planowanie może przejść do
samej biblioteki podatnej. W planie rozróżniane są `artifact`, `vulnerableArtifact`
i `directRoot`; dzięki temu wpis opisuje zarówno faktyczną zmianę, jak i źródło
transytywnego wystąpienia.

Program wymaga Javy oraz dostępnego polecenia Git. Platforma Maven wymaga także Maven; platforma .NET wymaga SDK `dotnet` do restore/build/test. Dla źródła raportu `owasp` wymagany jest dostęp sieciowy do odpowiednich feedów i usług używanych przez OWASP Dependency-Check.

## KOMENDY

### `scan`

Nowa analiza repozytorium i raportu. Standardowo wymaga `--report-source`. Dla źródła `file` wymagany jest także `--report-input`; źródło `owasp` uruchamia plugin [Dependency-Check](https://github.com/dependency-check/DependencyCheck) i tworzy raport w workspace.

Opcja `--update-all` rozszerza `scan` o przygotowanie planu aktualizacji wszystkich
kwalifikujących się bezpośrednich zależności, zewnętrznych parentów i importowanych
BOM-ów, z użyciem tego samego `--update-level` i cache wersji. Może być użyta bez
raportu:

```bash
sca-fix-cli scan --repository ./checkout --update-all
sca-fix-cli scan --repository ./checkout --update-all \
  --report-source file --report-input ./dependency-check-report.json
sca-fix-cli scan --repository ./checkout --update-all --apply --commit
```

Bez raportu wykonywane jest wyłącznie planowanie `UPDATE_ALL`; z raportem najpierw
uruchamiane jest zwykłe planowanie podatności na stanie źródłowym, a dopiero potem
etap `UPDATE_ALL`. Zmiany `UPDATE_ALL` są walidowane na tymczasowych kopiach POM-ów,
a bez `--apply` checkout pozostaje niezmieniony. Aktualizacje lokalnych projektów,
parentów i BOM-ów są pomijane. W `config.json` odpowiednikiem parametru jest
`updateAll: true`.

Jeśli poprzednie wykonanie zostało przerwane po utworzeniu kopii bezpieczeństwa
POM-u, nowy pipeline nie rozpocznie pracy, dopóki stan repozytorium nie zostanie
naprawiony. Służy do tego `--repair`:

```bash
sca-fix-cli scan --repository ./checkout --repair
```

Opcja działa wyłącznie z komendą `scan` i jest wykonywana przed pierwszym etapem
pipeline. CLI wyszukuje w repozytorium pliki z przyrostkiem `.scafix-backup`,
przywraca z nich odpowiadające pliki źródłowe, a następnie usuwa wykorzystane
kopie. Po udanej naprawie CLI kontynuuje wykonanie i uruchamia zwykły skan na
naprawionych źródłach. Dzięki temu `--repair` można dodawać profilaktycznie do
wywołań `scan`. Jeśli takie kopie istnieją i `--repair` nie został podany, CLI
kończy się błędem oraz wskazuje konieczność uruchomienia `scan --repair`.

### `override-review`

Uruchamia Discovery, analizę Maven i przegląd lokalnych nadpisań bez raportu
podatności. Nie przyjmuje `--report-source` ani `--report-input`.

Przegląd analizuje kolejno lokalne elementy, które mogą być redundantne względem
parenta lub importowanego BOM-u:

- `REMOVE_VERSION` usuwa lokalną wersję dependency, jeżeli równoważny
  `dependencyManagement` nadal zapewnia wersję równą lub nowszą;
- `REMOVE_DEPENDENCY_MANAGEMENT` usuwa lokalny wpis management, jeżeli po jego
  usunięciu Maven odziedziczy równoważny wpis z parenta albo BOM-u;
- `REMOVE_PROPERTY` usuwa property, jeżeli po jej usunięciu wszystkie zależności
  korzystające z tej konkretnej deklaracji nadal otrzymują wersje równą lub
  nowszą od bazowych.

Każda próba jest wykonywana na tymczasowej kopii POM-u. Zaakceptowane próby są
łączone w jeden sandbox, więc późniejsze decyzje widzą wcześniejsze uproszczenia.
Po zakończeniu oryginalne POM-y są przywracane, a zaakceptowane operacje trafiają
do `plan.json`. Mechanizm nie tworzy już `REMOVE_CVE_OVERRIDE`; override CVE jest
upraszczany przez `REMOVE_DEPENDENCY_MANAGEMENT` i ewentualnie
`REMOVE_PROPERTY`.

Przykład pełnego przeglądu:

```text
sca-fix-cli override-review --repository ./checkout --projects com.example:service
```

Ten sam przegląd można dołączyć do zwykłego skanu przez `--override-review`.

### `apply`

Stosuje istniejący plan. Wymaga dokładnie jednego źródła planu: `--plan` albo `--workspace`.

### Platforma .NET

Przykład skanu istniejącego checkoutu .NET z raportem OWASP Dependency-Check:

```shell
sca-fix-cli scan --platform DOTNET --repository ./eShop \
  --report-source file --report-input ./dependency-check-report.json
```

Dla `--report-source owasp` CLI uruchamia lokalne polecenie [`dependency-check`](https://github.com/dependency-check/DependencyCheck)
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
: Lokalny checkout Git albo adres repozytorium do użycia przez operację. Domyślnie używany jest bieżący katalog (`.`). Przy pracy na istniejącym checkoutcie możesz podać ścieżkę do jego katalogu.

`--platform MAVEN|DOTNET`
: Wybiera platformę analizowaną przez pipeline. `MAVEN` jest wartością domyślną i zachowuje dotychczasowe działanie. Wartość jest zapisywana w `config.json` workspace'u i może być ustawiona jako `platform` w pliku konfiguracyjnym.

`--projects LISTA`
: Projekty Maven do uwzględnienia, podane jako lista `groupId:artifactId`, oddzielona przecinkami. Domyślnie `*`, czyli wszystkie wykryte projekty.

`--folders LISTA`
: Dodaje projekty, których `pom.xml` znajduje się w podanych folderach repozytorium
  lub w ich podfolderach. Folder może być względny względem repozytorium albo
  absolutny, ale po normalizacji musi znajdować się w repozytorium.

`--skip-projects LISTA`
: Końcowo wyklucza projekty dopasowane po `groupId:artifactId`. Obsługuje wildcard
  `*` tak samo jak `--projects`.

`--skip-folders LISTA`
: Końcowo wyklucza każdy projekt, którego ścieżka do `pom.xml` spełnia
  `skipFolder.isSubpath(projectPath)`. Obejmuje cały wskazany podkatalog,
  niezależnie od tego, czy projekt jest parentem, BOM-em czy zwykłym projektem.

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

`--repair`
: Dostępne wyłącznie dla `scan`. Przed startem pipeline przywraca pliki źródłowe
  z pozostawionych po przerwanym lub błędnym przebiegu kopii `*.scafix-backup`,
  a następnie usuwa te kopie. Po naprawie ten sam proces kontynuuje zwykły
  `scan`, również wtedy, gdy nie znaleziono żadnych kopii. Dzięki temu parametr
  może być używany profilaktycznie. Jeżeli kopie istnieją bez podania
  `--repair`, CLI przerywa działanie i wskazuje tę opcję.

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

`--version-pattern LISTA`
: Definiuje reguły `groupId:artifactId:regex` dopasowywane do całej wersji.
  Obie wersje muszą pasować przez `Matcher.matches()`, a grupy przechwytujące
  muszą mieć identyczne wartości. Pattern jest dodatkowym filtrem stosowanym
  po ustaleniu `update-level` i nie zastępuje ani globalnego poziomu, ani
  reguł `customUpdateLevels`; nie ma dodatkowego, wbudowanego dopasowania
  kwalifikatora po `-`.

`--cve-override-version-pattern LISTA`
: Analogiczne dodatkowe filtry używane wyłącznie dla rekomendacji
  `CVE_OVERRIDE`; nie ustalają poziomu aktualizacji.

Kolejność wyboru poziomu aktualizacji dla biblioteki jest następująca:

1. `--custom-update-level`, jeśli reguła pasuje do `groupId:artifactId`;
2. `--update-level` przekazany w CLI;
3. `updateLevel` z pliku wskazanego przez `--config`;
4. `updateLevel` z `workspace/config.json` przy `--continue`;
5. wartość domyślna `MINOR`.

Po ustaleniu poziomu aktualizacji kandydat musi spełnić jego ograniczenia
`MAJOR`, `MINOR` albo `PATCH`. Dopiero potem stosowany jest pasujący
`--version-pattern`, który może odrzucić wersję niespełniającą wymaganego
kształtu, np. niezgodnego kwalifikatora lub jego fragmentu. Pattern nie zmienia
zakresu dozwolonej aktualizacji — jedynie go zawęża.

Dla strategii `CVE_OVERRIDE` poziom jest ustalany z
`cveOverrideCustomUpdateLevels`, następnie z `cveOverrideUpdateLevel` z CLI,
konfiguracji `--config`, konfiguracji workspace’u albo — w razie braku tych
wartości — z poziomu zwykłego, a na końcu z `PATCH`. Dopiero po tym kandydat
przechodzi oba filtry, jeśli są skonfigurowane: wspólny
`--version-pattern`, a następnie dodatkowy
`--cve-override-version-pattern`. Brak dopasowania któregokolwiek filtra
odrzuca kandydata.
Pattern nie stosuje dodatkowej reguły kwalifikatora wersji po znaku `-`;
wymagane zachowanie należy opisać bezpośrednio w wyrażeniu regularnym.

### Wybór rekomendowanej wersji Maven

Poziom `update-level` analizuje pierwsze trzy numery wersji:

- `PATCH` nie zmienia `major` ani `minor`;
- `MINOR` nie zmienia `major`;
- `MAJOR` dopuszcza zmianę `major`;
- brakujący `minor` lub `patch` jest traktowany jako `0`;
- dodatkowe człony oraz kwalifikator po `-` nie są domyślnie wymagane do
  zgodności.

Kwalifikator nie musi więc być taki sam. Przykładowo dopuszczalne są zmiany:

```text
1.2.3-01              -> 1.2.3-03
1.2.3                 -> 1.2.3.1
1.2.3-alpha           -> 1.2.3-beta
2.32-jdk21-SNAPSHOT   -> 2.32-migrated-SNAPSHOT
```

Wersje są wybierane w kolejności zapisanej w `maven-metadata.xml`. System
przechodzi od końca tej listy i wybiera pierwszą wersję spełniającą poziom
aktualizacji oraz aktywny pattern. Jeżeli pierwszą pasującą wersją jest wersja
bieżąca, rekomendacja nie powstaje. Nie jest wykonywane dodatkowe sortowanie
według `MavenVersionComparator`.

Przykładowo dla listy:

```text
2.32-jdk21-SNAPSHOT
2.32-jdk21-base-SNAPSHOT
2.32-migrated-SNAPSHOT
3.49
```

oraz `update-level=MINOR`, rekomendacją będzie
`2.32-migrated-SNAPSHOT`, a `3.49` zostanie odrzucone z powodu zmiany major.

Jeżeli konieczne jest ograniczenie kwalifikatora, należy użyć
`--version-pattern` lub `--cve-override-version-pattern`. Pattern
jest dopasowywany do całej wersji i może jawnie wymusić zgodność wybranego
fragmentu.


`--ambiguous-strategy STRATEGIA`
: Sposób wyboru wystąpień, gdy ta sama biblioteka ma wiele ścieżek. Obsługiwane wartości: `ALL`, `SKIP`, `COMMON_SOURCE`. Domyślnie `ALL`.

`--version-match EXACT|IGNORE`
: Sposób dopasowania wersji biblioteki z raportu do wersji rozwiązanej w drzewie
  zależności. `EXACT` (domyślnie) planuje tylko occurrence z wersją równą wersji
  raportowanej. `IGNORE` dopasowuje wystąpienia wyłącznie po
  `groupId:artifactId`, niezależnie od wersji. Różnica wersji nie generuje
  warningu `REPORT_VERSION_MISMATCH`.

`--validate-change ALWAYS|NEVER` steruje walidacją techniczną pojedynczej
zmiany podczas planowania. Domyślne `NEVER` pomija walidację przez Maven.
`ALWAYS` wymusza walidację, a `NEVER` zapisuje poprawnie zastosowaną zmianę bez generowania
effective-POM-u i dependency-tree dla tej próby; stan cache zostaje jedynie
unieważniony i może zostać odświeżony leniwie przez kolejny etap.

`--parent-property-override-strategy PROJECT|DEEPEST_PARENT`
: Miejsce zapisu `PARENT_PROPERTY_OVERRIDE`. `DEEPEST_PARENT` (domyślnie) wybiera ostatni lokalny projekt przed zewnętrzną granicą źródła wersji, a `PROJECT` zapisuje override w analizowanym projekcie.

`--version-info-ttl TTL`
: Czas przechowywania informacji o wersjach w cache, osobno dla release i snapshot. Przykład: `R1d,S10m` oznacza jeden dzień dla release i 10 minut dla snapshotów.

`--threads LICZBA`
: Maksymalna liczba projektów Maven analizowanych równolegle podczas generowania effective POM-ów i drzew zależności. Wartość musi być dodatnia; domyślnie `1`, co zachowuje wykonanie sekwencyjne.

`--override-review`
: Dodaje przegląd override’ów do zwykłego skanu.

`--apply`
: Po przygotowaniu planu stosuje go w ramach tego samego skanu. Przy tej opcji nie podaje się `--plan`; do `scan --apply` można także dodać `--commit`, `--branch` i `--push`.

`--disable-strategy LISTA`
: Wyłącza wskazane strategie podczas stosowania planu. Strategie podaje się po przecinku, np. `CVE_OVERRIDE,DIRECT_DEPENDENCY`. Dostępne tylko dla `apply` lub `scan --apply`.

`--skip-libraries LISTA`
: Pomija wskazane biblioteki podczas planowania i stosowania planu. Reguły mogą
  wskazywać `groupId`, `groupId:artifactId` lub
  `groupId:artifactId:wzorzecWersji`; `*` oznacza dowolny ciąg znaków. Bez `*`
  wersja musi być dokładna. Reguła jest stosowana także do bezpośredniego roota
  rozpatrywanego jako fallback dla podatności tranzytywnej. Wiele reguł rozdziela
  się przecinkami.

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

`--branch NAZWA`
: Określa branch roboczy, na który mają zostać zastosowane i ewentualnie wypchnięte zmiany.
  Jeżeli różni się od bieżącego brancha, CLI tworzy go od bieżącego brancha, wykonuje
  pipeline, a po zakończeniu wraca na branch bazowy. Istniejący lokalny branch o tej
  nazwie jest usuwany przed utworzeniem, aby zawsze zaczynać od aktualnej bazy.
  Bez `--branch` zmiany są wykonywane na bieżącym branchu.

`--push no-force|force|force-with-lease`
: Po commicie wysyła zmiany na zdalne repozytorium. `no-force` wykonuje zwykły push,
  `force` używa `--force`, a `force-with-lease` używa `--force-with-lease`.
  Sam `--push` automatycznie włącza `--apply` i `--commit`. Nie można go łączyć
  z `--ignore-local-changes`. Jeżeli nie podano `--branch`, push dotyczy bieżącego
  brancha.

Opcje `--repository`, `--config`, `--workspace-root`, `--poms-root`, `--verbose`, `--proxy-*`, `--disable-strategy` i `--skip-libraries` mogą być używane razem z `apply`, z zachowaniem ograniczeń opisanych powyżej.

### Przełączniki commit/push dla `scan`

`--commit`, `--branch` i `--push` mogą być użyte z `scan --apply`, aby po automatycznym
zastosowaniu planu utworzyć commit i wysłać go na branch. `--push` wymaga commita,
ale włącza go automatycznie. Przy wskazanym `--branch` CLI wykonuje operację na
odtworzonym branchu roboczym i po sukcesie wraca na branch bazowy.

## SZCZEGÓŁOWY PRZEWODNIK PO PARAMETRACH

Poniższy rozdział opisuje parametry operacyjnie: jakie wartości przyjmują,
jak wpływają na pipeline i kiedy warto ich użyć. W przykładach wielowartościowe
parametry są zapisane jako jedna wartość rozdzielona przecinkami. W PowerShellu
całą listę najlepiej ująć w pojedynczy cudzysłów, aby znaki `*`, `(` i `)` nie
zostały zinterpretowane przez powłokę.

### Zakres analizy i wznowienie

`--repository ŚCIEŻKA|URL` wskazuje checkout, na którym wykonywana jest analiza.
Dla lokalnego checkoutu jest to katalog zawierający `.git`. Adres URL może być
użyty przez operacje, które potrafią przygotować checkout; przy pracy na już
istniejącym repozytorium podawaj ścieżkę lokalną.

`--platform MAVEN|DOTNET` wybiera adapter technologii. `MAVEN` jest domyślne,
a `DOTNET` używa plików `*.csproj`, `project.assets.json`, `Directory.Packages.props`
i feedów NuGet.

`--projects` ogranicza analizowane projekty. Każdy element ma postać
`groupId:artifactId`; `*` oznacza dowolny fragment i może wystąpić w obu częściach.
Elementy rozdziela się przecinkami:

```bash
--projects 'pl.example:api,pl.example:worker'
--projects 'pl.example:*'
--projects '*:*'
```

Bez `--projects` CLI obejmuje wszystkie widoczne projekty w repozytorium. Lista
nie jest tylko filtrem raportu: ogranicza też projekty, dla których wykonywane są
etapy discovery i analiza Maven.

`--managed-external-projects` rozszerza listę projektów traktowanych jako
zarządzane podczas ustalania strategii zewnętrznych parentów. Używa tego samego
formatu wildcardów:

```bash
--managed-external-projects 'com.company:shared-parent,org.springframework.boot:*'
```

`--continue ID` wznawia workspace, a `--restart ID` rozpoczyna nowy przebieg na
podstawie jego konfiguracji. Opcje są wzajemnie wykluczające. Przy `--continue`
parametry są odczytywane z `workspace/config.json`, więc zwykle wystarczy:

```bash
sca-fix-cli scan --continue 20261212.1
sca-fix-cli scan --restart 20261212.1 --config ./override.json
```

`--ignore-local-changes` pozwala analizować checkout z lokalnymi zmianami.
Może być użyte również przy `apply`, ale wtedy każdy tryb `--push` jest zablokowany.

### Raport podatności

`--report-source file|owasp` wybiera źródło raportu:

```bash
sca-fix-cli scan --repository ./checkout \
  --report-source file --report-input ./dependency-check-report.json

sca-fix-cli scan --repository ./checkout \
  --report-source owasp --nvd-api-key "$env:NVD_API_KEY"
```

`file` wymaga `--report-input`. `owasp` uruchamia właściwe narzędzie dla
wybranej platformy: plugin Maven dla `MAVEN` albo [`dependency-check`](https://github.com/dependency-check/DependencyCheck) dla
`DOTNET`. `--nvd-api-key` przekazuje klucz do skanera; jego wartość może zostać
pobrana z `NVD_API_KEY` i nie jest prezentowana w logu wartości końcowych.

`--nvd-api-server-id` i `--oss-index-server-id` wskazują identyfikatory
poświadczeń Maven używane przez OWASP Dependency-Check. Domyślne wartości to
odpowiednio `nvd` i `ossindex`:

```bash
--nvd-api-server-id nvd-private --oss-index-server-id ossindex-private
```

`--dependency-check-version` wybiera wersję pluginu OWASP Dependency-Check,
np. `--dependency-check-version 12.1.9`. `--report-format` pozostaje opcją
kompatybilności konfiguracji; pipeline zapisuje raport JSON.

### Poziom aktualizacji

`--update-level MAJOR|MINOR|PATCH` ustala maksymalny zakres zwykłych
rekomendacji. `PATCH` nie zmienia major ani minor, `MINOR` nie zmienia major,
a `MAJOR` dopuszcza wszystkie poziomy:

```bash
--update-level PATCH
```

`--cve-override-update-level` działa tylko dla strategii `CVE_OVERRIDE` i ma
niezależny, bezpieczniejszy domyślny poziom `PATCH`. Kolejność ustalania tej
wartości to: parametr CLI, `cveOverrideUpdateLevel` z `--config`, ta sama
wartość z konfiguracji workspace, `--update-level`, `updateLevel` z `--config`,
`updateLevel` z workspace, a na końcu `PATCH`.

Reguły `--custom-update-level` nadpisują poziom dla konkretnej biblioteki.
Format pojedynczego elementu to `groupId:artifactId:level`; `*` jest wildcardem
substring, a przy kilku pasujących regułach wygrywa ta z dłuższą częścią literalną:

```bash
--custom-update-level 'org.springframework.boot:*:PATCH,org.apache.commons:commons-lang3:MINOR'
```

Reguły `--custom-update-level` określają poziom przed globalnym
`--update-level`; patterny nie uczestniczą w wyborze poziomu.
`--cve-override-custom-update-level` ma identyczny format, lecz działa wyłącznie
dla `CVE_OVERRIDE`:

```bash
--cve-override-custom-update-level 'org.example:*:PATCH,com.company:legacy:MINOR'
```

`--version-pattern` przyjmuje `groupId:artifactId:regex`. Regex porównuje
całą bieżącą i docelową wersję przez `Matcher.matches()`. Wszystkie grupy
przechwytujące muszą mieć identyczne wartości, co pozwala wymusić zgodność
wybranego członu wersji:

```bash
--version-pattern 'com.example.spring.boot:example-starter-parent:.*spring-boot-(\d+)(?:\.\d+).*'
```

Pattern nie ma pierwszeństwa w wyborze poziomu — jest filtrem wykonywanym po
`--custom-update-level` i `--update-level`. Jeżeli kwalifikator ma być zgodny,
trzeba uwzględnić go w regexie; odrzucenie kandydata nie powoduje przejścia na
inny poziom aktualizacji.
`--cve-override-version-pattern` jest dodatkowym filtrem tylko dla
`CVE_OVERRIDE`. W rekomendacji CVE sprawdzany jest również wspólny
`--version-pattern`:

```bash
--cve-override-version-pattern 'org.example:library:1\.(\d+)\..*'
```

Kolejność dla zwykłej rekomendacji jest więc następująca:

1. ustalenie poziomu przez pasujący `--custom-update-level`;
2. fallback do `--update-level` z CLI, konfiguracji lub workspace, a następnie
   `MINOR`;
3. filtrowanie kandydatów przez `--version-pattern`;
4. dodatkowe filtrowanie kandydatów CVE przez
   `--cve-override-version-pattern`.

For `scan --update-all`, the same per-coordinate level rules are applied to
direct dependencies, external parents, imported BOMs, and property-controlled
declarations. A rule such as `--custom-update-level
org.apache:*:PATCH` therefore also applies to the dependency or parent being
updated by `UPDATE_ALL`, not only to libraries from a vulnerability report.

### Wybór wystąpień i miejsce override’u

`--ambiguous-strategy` określa zachowanie, gdy biblioteka ma kilka wystąpień
lub ścieżek. Dostępne wartości:

| Wartość | Działanie |
|---|---|
| `SKIP` | pomija niejednoznaczną bibliotekę i tworzy ostrzeżenie; |
| `COMMON_SOURCE` | wybiera tylko wystąpienia mające wspólne źródło zmiany; |
| `ALL` | analizuje wszystkie dopasowane wystąpienia; |

Domyślna wartość to `ALL`. Przykład bezpiecznego pominięcia
niejednoznacznych ścieżek:

```bash
--ambiguous-strategy SKIP
```

`--parent-property-override-strategy` wskazuje, gdzie zapisać override property,
gdy wersja pochodzi z zewnętrznego parenta:

| Wartość | Działanie |
|---|---|
| `PROJECT` | zapis w projekcie, dla którego utworzono plan; |
| `DEEPEST_PARENT` | zapis w najbliższym źródłu, ostatnim lokalnym parentcie przed granicą zewnętrzną. |

`DEEPEST_PARENT` jest wartością domyślną:

```bash
--parent-property-override-strategy DEEPEST_PARENT
```

### Zastosowanie planu

`--disable-strategy` przyjmuje listę strategii, które mają zostać pominięte
wyłącznie podczas `apply` lub `scan --apply`. Pozostałe strategie nadal mogą
być planowane:

```bash
--disable-strategy 'CVE_OVERRIDE,UPGRADE_EXT_PARENT'
```

`--skip-libraries` przyjmuje listę selektorów bibliotek. Selektor może oznaczać cały
groupId, parę groupId/artifactId albo dokładny wzorzec wersji z wildcardem `*`:

```bash
--skip-libraries 'com.google.guava,org.apache:commons-collections4,org.wso2:test-unit:3.*'
```

W tym przykładzie pomijane są wszystkie biblioteki z `com.google.guava`,
`org.apache:commons-collections4` oraz wersje `org.wso2:test-unit` pasujące do
wzorca `3.*`. Pasujące pozycje są zachowywane w planie ze statusem `SKIPPED`;
nie są modyfikowane podczas planowania ani późniejszego `apply`.

`--apply` dołączone do `scan` automatycznie stosuje wygenerowany plan. Można
połączyć je z `--commit`, `--branch` i `--push`:

```bash
sca-fix-cli scan --repository ./checkout --report-source file \
  --report-input ./report.json --apply \
  --disable-strategy CVE_OVERRIDE --skip-libraries 'org.legacy:*' \
  --branch security-updates --push no-force
```

### Cache, proxy i wydajność

`--version-info-ttl R1d,S10m` ustawia TTL informacji o wersjach: `R` dla release,
`S` dla snapshot. Przykład oznacza jeden dzień dla release i 10 minut dla snapshot.

`--threads LICZBA` ustala równoległość analizy Maven, np. `--threads 5`.
`--proxy-host`, `--proxy-port`, `--proxy-username` i `--proxy-password` jawnie
konfigurują proxy. Host i port są wymagane razem, a poświadczenia tylko wtedy,
gdy proxy wymaga logowania:

```bash
--proxy-host proxy.example.com --proxy-port 8080 \
--proxy-username build --proxy-password "$env:PROXY_PASSWORD"
```

Jeżeli proxy nie podano w CLI, używane są wartości z konfiguracji workspace,
`--config`, a następnie z Maven `settings.xml` zgodnie z konfiguracją aplikacji.

### Pliki konfiguracyjne i priorytet

Parametry można przekazać przez JSON wskazany `--config` albo zapisać w workspace.
Priorytet jest następujący: wartości domyślne, workspace `config.json`, plik
`--config`, a na końcu parametry podane bezpośrednio w CLI. Nazwy JSON używają
camelCase, np. `ambiguousStrategy`, `parentPropertyOverrideStrategy` oraz
`customUpdateLevels`.

## KONFIGURACJA JSON

Ustawienia workflow publikacji można również zapisać w konfiguracji jako `branch`
i `push`. Przykładowo:

```json
{
  "branch": "dependency-updates",
  "push": "force-with-lease"
}
```

`push` przyjmuje wartości `no-force`, `force` albo `force-with-lease`. Ustawienie
`push` włącza automatycznie zastosowanie planu i commit; `branch` jest opcjonalny.

Reguły poziomu aktualizacji można zapisać jako tablice `customUpdateLevels` oraz
`cveOverrideCustomUpdateLevels`, `versionPatterns` oraz
`cveOverrideVersionPatterns`, np.:

```json
{
  "updateLevel": "MINOR",
  "customUpdateLevels": ["org.springframework.boot:*:PATCH"],
  "cveOverrideUpdateLevel": "PATCH",
  "cveOverrideCustomUpdateLevels": ["org.apache:*:PATCH"],
  "versionPatterns": ["org.example:library:.*-line-(\\d+)-.*"],
  "cveOverrideVersionPatterns": ["org.example:library:.*-line-(\\d+)-.*"]
}
```

Plik `--config` jest obiektem JSON. Klucze mogą używać nazw CLI (`report-source`) albo nazw camelCase (`reportSource`). Obsługiwane są między innymi: `repository`, `projects`, `skipProjects`, `folders`, `skipFolders`, `managedExternalProjects`, `reportSource`, `reportInput`, `reportOutput`, `updateLevel`, `cveOverrideUpdateLevel`, `customUpdateLevels`, `cveOverrideCustomUpdateLevels`, `versionPatterns`, `cveOverrideVersionPatterns`, `ambiguousStrategy`, `parentPropertyOverrideStrategy`, `versionInfoTtl`, `threads`, `ignoreLocalChanges`, `overrideReview`, `workspaceRoot`, `pomsRoot`, `nvdApiKey`, `nvdApiServerId`, `ossIndexServerId`, `dependencyCheckVersion`, `reportFormat`, `proxyHost`, `proxyPort`, `proxyUsername`, `proxyPassword`, `disableStrategy`/`disabledStrategies` oraz `skipLibraries`. `reportOutput` i `reportFormat` są obecnie przyjmowane, ale pipeline ich nie stosuje: raport OWASP pozostaje JSON-em, a jego katalog i nazwa są wyznaczane przez workspace.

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
  "parentPropertyOverrideStrategy": "DEEPEST_PARENT",
  "threads": 5
}
```

Kolejność pierwszeństwa ustawień: wartości domyślne, konfiguracja workspace'u, `--config`, a następnie opcje CLI. Dla ustawień proxy wartości z `settings.xml` Maven mogą być użyte jako źródło niższego priorytetu. Opcje branch/push można zapisać jako `branch` i `push`.

Parametry listowe są scalane zamiast nadpisywane. Wartości z późniejszego źródła
są dopisywane po wcześniejszych, a duplikaty usuwane z zachowaniem pierwszego
wystąpienia. Dotyczy to `projects`, `disableStrategy`, `skipLibraries`,
`projects`, `skipProjects`, `folders`, `skipFolders`, `customUpdateLevels`, `cveOverrideCustomUpdateLevels`, `versionPatterns`,
`cveOverrideVersionPatterns`, `rejectPatterns`,
`cveOverrideRejectPatterns` oraz `managedExternalProjects`. Listy można podawać
jako tablice JSON albo jako wartości rozdzielane przecinkami. Brak wartości
`projects` i `folders` oznacza wszystkie projekty repozytorium; jawne wartości
obu parametrów tworzą zakres addytywny.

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
sca-fix-cli apply --workspace 20261129-120000 --disable-strategy CVE_OVERRIDE --skip-libraries org.example:legacy-lib
```

Nie stosuje wpisów `CVE_OVERRIDE` i pomija zmiany dotyczące wskazanego artefaktu.

### Zastosowanie planu z pliku i commit

```text
sca-fix-cli apply --repository ./checkout --plan ./plan.json --commit
```

Plan jest czytany z pliku, zmiany są nakładane, a następnie zapisywane w commicie.
Treść commita zawiera tabelę `Plan` z pozycjami zastosowanymi w tym commicie
oraz kolumnami `Dependency / Property Name`, `Current`, `Target`, `Project` i
`Strategy`. Dla zmian property pierwsza kolumna zawiera nazwę property, ponieważ
jedna zmiana może zarządzać wieloma bibliotekami.

Własny komunikat można zdefiniować przez `--commit-message-pattern` albo
`commitMessagePattern` w konfiguracji JSON. Obsługiwane znaczniki to:
`${current.date}` (`yyyy-MM-dd`), `${current.time}` (`HH:mm:ss`),
`${current.datetime}`, `${current.branch}`, `${target.branch}`,
`${current.commit}`, `${plan.id}`, `${plan.table}` (alias `${plan}`) oraz
`${plan.list}`. Sekwencje `\n` i `\t` są zamieniane na nową linię i tabulator.
Tabela i lista obejmują wyłącznie pozycje `APPLIED`. Przykład:

```text
sca-fix-cli scan --apply --commit --commit-message-pattern "SCA-Fix ${current.datetime} on ${current.commit}:\n${plan.table}"
```

### Commit i push po automatycznym zastosowaniu

```text
sca-fix-cli scan --repository ./checkout --report-source file --report-input ./report.json --branch security-updates --push no-force
```

Po skanowaniu CLI stosuje plan, tworzy commit i wysyła go na branch `security-updates`.
Tryb `no-force` jest zwykłym pushem; można go zastąpić `force` albo
`force-with-lease`. Push nie może być łączony z `--ignore-local-changes`.

Przykład idempotentnego uruchomienia na branchu przeznaczonym dla pull requesta:

```text
sca-fix-cli scan --repository ./checkout --report-source file \
  --report-input ./report.json --branch dependency-updates \
  --push force-with-lease
```

Jeżeli `dependency-updates` różni się od bieżącego brancha, CLI odtwarza lokalny
branch od aktualnej bazy, wykonuje `apply`, commit i push, a następnie wraca na
branch bazowy. Ponowne uruchomienie z tym samym `--branch` aktualizuje ten sam
branch z bieżącej bazy. W przypadku niepowodzenia pipeline próbuje przywrócić
branch bazowy i wycofać lokalne zmiany.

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

Opcja `--result SUCCESS|UPGRADE` jest dostępna dla `scan` oraz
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
sca-fix-cli scan --repository ./checkout --update-all --result UPGRADE
sca-fix-cli override-review --repository ./checkout --result UPGRADE
```
### Wzorce odrzucania wersji

`--reject-pattern` przyjmuje reguły `groupId:artifactId:versionRegex`. Wildcard
`*` działa w `groupId` i `artifactId`, a regex wersji jest sprawdzany przez
`Matcher.find()`. Przykład:

```shell
sca-fix-cli scan --reject-pattern "*:*:(?i)(alfa|beta|snapshot)"
```

`--cve-override-reject-pattern` dodaje reguły używane dla `CVE_OVERRIDE`.
Globalne `--reject-pattern` obowiązują również w tej ścieżce; przy braku reguł
CVE działa fallback do reguł globalnych. W `config.json` odpowiednikiem są
tablice `rejectPatterns` i `cveOverrideRejectPatterns`.
