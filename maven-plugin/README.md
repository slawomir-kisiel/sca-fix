# SCA-fix Maven Plugin

Plugin uruchamia wspólny pipeline SCA-fix bezpośrednio z Maven. Cele analizujące
korzystają z runtime CLI i modułu `core`; nie zawierają osobnej implementacji
planowania.

## Cele

| Goal | Działanie |
| --- | --- |
| `scan` | Analiza raportu i przygotowanie planu; obsługuje źródło `file` lub `owasp`. |
| `override-review` | Analiza Maven i przegląd lokalnych nadpisań bez raportu. |
| `apply` | Jawne zastosowanie planu wskazanego przez `scaFix.plan` albo `scaFix.workspace`. |
| `help` | Wyświetlenie tej samej pomocy co `sca-fix-cli --help`. |

Aktualizację wszystkich kwalifikujących się zależności, parentów i BOM-ów można
włączyć w goalu `scan` przez `-DscaFix.updateAll=true`. Działa ona również bez
raportu podatności; z raportem jest pierwszym etapem przed zwykłym planowaniem.

Uruchom goal bezpośrednio przez pełne współrzędne pluginu albo po jego
zainstalowaniu przez lokalny prefix:

```bash
mvn pl.sca:sca-fix-maven-plugin:0.8.0:scan -DscaFix.reportSource=file -DscaFix.reportInput=report.json
mvn sca-fix:override-review
mvn sca-fix:scan -DscaFix.updateAll=true -DscaFix.updateLevel=MINOR
mvn sca-fix:help
```

Goal `override-review` sprawdza, czy lokalne nadpisania w POM-ach mogą zostać
usunięte bez pogorszenia effective POM-u. W ramach jednego kumulatywnego
sandboxu może utworzyć planowane operacje `REMOVE_VERSION`,
`REMOVE_DEPENDENCY_MANAGEMENT` i `REMOVE_PROPERTY`. Odpowiednie sprawdzenia są
wykonywane przez Maven po każdej tymczasowej zmianie, a oryginalne POM-y są
przywracane po zakończeniu analizy.

Strategia `REMOVE_CVE_OVERRIDE` nie jest już używana. Lokalny override CVE jest
upraszczany przez usunięcie redundantnego wpisu `dependencyManagement`, a gdy
property nie ma już innych użytkowników — przez zależne `REMOVE_PROPERTY`.

Domyślnym repozytorium jest `${project.baseDir}`. Workspace i cache POM-ów
znajdują się domyślnie w `${project.build.directory}/scafix/workspaces` oraz
`${project.build.directory}/scafix/poms`.

## Tryb wyniku goalu

Parametr `scaFix.mode` jest niezależny od nazwy goalu i przyjmuje:

| Wartość | Znaczenie |
| --- | --- |
| `normal` (domyślnie) | Goal kończy się błędem Maven, gdy wynik pipeline'u zawiera `error`. Same warnings nie przerywają buildu. |
| `quiet` | Pipeline prezentuje plan i diagnostykę, ale jego błędy nie zmieniają wyniku buildu. Nieprawidłowa konfiguracja goalu nadal kończy się błędem. |
| `up-to-date` | Goal kończy się błędem, jeśli po wykonaniu pozostaje pozycja `PLANNED`. Przy `scaFix.apply=true` pomyślne zastosowanie wszystkich zmian kończy się sukcesem. |

Przykład walidacji aktualności:

```bash
mvn sca-fix:scan -DscaFix.reportSource=file -DscaFix.reportInput=report.json -DscaFix.mode=up-to-date
```

## Parametry

Wartości CLI są dostępne jako właściwości Maven z prefiksem `scaFix.`. Nazwy
właściwości używają camelCase; listy pozostają rozdzielane przecinkami. Listy
z właściwości Maven są scalane z listami odczytanymi z `scaFix.config` oraz
workspace'u, a duplikaty są usuwane z zachowaniem pierwszej kolejności. Dotyczy
to `scaFix.projects`, `scaFix.disableStrategy`, `scaFix.skipLibraries`, reguł
poziomów i patternów, `scaFix.managedExternalProjects` oraz reguł odrzucania
wersji. Wartość `scaFix.projects` zastępuje jedynie domyślny zakres `*`, nie
pozostałe jawnie skonfigurowane selektory.

| Opcja CLI | Właściwość Maven | Uwagi |
| --- | --- | --- |
| `--config` | `scaFix.config` | Plik konfiguracji JSON. |
| `--repository` | `scaFix.repository` | Domyślnie katalog bazowy projektu Maven. |
| `--projects` | `scaFix.projects` | Zakres projektów do analizy: lista `groupId:artifactId` lub `*`; domyślnie bieżący projekt i jego moduły. |
| `--skip-projects` | `scaFix.skipProjects` | Końcowo wyklucza projekty dopasowane po `groupId:artifactId`, z wildcardem `*`. |
| `--folders` | `scaFix.folders` | Dodaje projekty z folderów repozytorium i ich podfolderów. |
| `--skip-folders` | `scaFix.skipFolders` | Wyklucza projekty z podanych folderów i całych podkatalogów. |
| `--managed-external-projects` | `scaFix.managedExternalProjects` | Lista zarządzanych zewnętrznych parentów `groupId:artifactId`. |
| `--workspace-root` | `scaFix.workspaceRoot` | Katalog workspace'ów. |
| `--poms-root` | `scaFix.pomsRoot` | Katalog cache POM-ów. |
| `--workspace` | `scaFix.workspace` | Workspace używany przez `apply`. |
| `--continue` | `scaFix.continue` | Identyfikator workspace do wznowienia. |
| `--restart` | `scaFix.restart` | Identyfikator workspace do restartu. |
| `--plan` | `scaFix.plan` | Plik planu dla goalu `apply`. |
| `--report-source` | `scaFix.reportSource` | `file` lub `owasp`; dla `scan`. |
| `--report-input` | `scaFix.reportInput` | Plik JSON dla źródła `file`. |
| `--report-output` | `scaFix.reportOutput` | Ścieżka raportu kanonicznego. |
| `--nvd-api-key` | `scaFix.nvdApiKey` | Jeśli brak, plugin korzysta ze zmiennej `NVD_API_KEY`. Wartość nie trafia do logu. |
| `--nvd-api-server-id` | `scaFix.nvdApiServerId` | Domyślnie `nvd`. |
| `--oss-index-server-id` | `scaFix.ossIndexServerId` | Domyślnie `ossindex`. |
| `--dependency-check-version` | `scaFix.dependencyCheckVersion` | Domyślnie `12.1.9`. |
| `--report-format` | `scaFix.reportFormat` | Domyślnie `json`. |
| `--update-all` | `scaFix.updateAll` | Włącza planowanie aktualizacji bezpośrednich zależności, zewnętrznych parentów i BOM-ów. |
| `--update-level` | `scaFix.updateLevel` | `MAJOR`, `MINOR` albo `PATCH`. |
| `--cve-override-update-level` | `scaFix.cveOverrideUpdateLevel` | Domyślnie `PATCH`. |
| `--custom-update-level` | `scaFix.customUpdateLevels` | Lista reguł `groupId:artifactId:level`; `*` oznacza substring. |
| `--cve-override-custom-update-level` | `scaFix.cveOverrideCustomUpdateLevels` | Reguły poziomu używane wyłącznie dla `CVE_OVERRIDE`. |
| `--version-pattern` | `scaFix.versionPatterns` | Dodatkowy filtr pełnej wersji stosowany po `update-level`; nie zastępuje poziomu ani reguł `custom-update-level`. |
| `--cve-override-version-pattern` | `scaFix.cveOverrideVersionPatterns` | Dodatkowy filtr pełnej wersji dla `CVE_OVERRIDE`; kandydat CVE musi przejść także wspólny `--version-pattern`. |
| `--parent-property-override-strategy` | `scaFix.parentPropertyOverrideStrategy` | Domyślnie `DEEPEST_PARENT`. Dostępne także `PROJECT`. |
| `--ambiguous-strategy` | `scaFix.ambiguousStrategy` | Wartości `ALL`, `SKIP`, `COMMON_SOURCE`; domyślnie `ALL`. |
| `--version-info-ttl` | `scaFix.versionInfoTtl` | Domyślnie `R1d,S10m`. |
| `--threads` | `scaFix.threads` | Dodatnia liczba wątków; domyślnie `1`. |
| `--disable-strategy` | `scaFix.disableStrategy` | Lista strategii wyłączanych przy apply. |
| `--skip-libraries` | `scaFix.skipLibraries` | Lista bibliotek pomijanych przy apply. |
| `--ignore-local-changes` | `scaFix.ignoreLocalChanges` | Domyślnie `false`; push jest wtedy blokowany. |
| `--apply` | `scaFix.apply` | Automatyczne zastosowanie planu w komendach, które je obsługują. |
| `--commit` | `scaFix.commit` | Commit zmian, gdy obsługuje go wybrany goal. |
| `--branch` | `scaFix.branch` | Opcjonalny branch roboczy; bez wartości zmiany są wykonywane na bieżącym branchu. |
| `--push` | `scaFix.push` | `no-force`, `force` albo `force-with-lease`; włącza `apply` i `commit`. |
| — | `scaFix.mode` | Tryb wyniku goalu: `normal`, `quiet` albo `up-to-date`; opisany poniżej. |
| `--override-review` | `scaFix.overrideReview` | Dodaje OverrideReview do `scan`. |
| `--verbose` | `scaFix.verbose` | Włącza szczegółowy output poleceń. |
| `--proxy-host` | `scaFix.proxyHost` | Host proxy Maven. |
| `--proxy-port` | `scaFix.proxyPort` | Port proxy Maven. |
| `--proxy-username` | `scaFix.proxyUsername` | Użytkownik proxy. |
| `--proxy-password` | `scaFix.proxyPassword` | Hasło proxy; nie jest logowane. |
| `--help` | goal `help` | Wyświetla pomoc i nie uruchamia pipeline'u. |

### Pomijanie aktualizacji przez `scaFix.skipLibraries`

`scaFix.skipLibraries` przyjmuje listę selektorów bibliotek rozdzielaną przecinkami.
Selektor może zawierać `groupId`, `groupId:artifactId` albo
`groupId:artifactId:wzorzecWersji`. Znak `*` oznacza dowolny ciąg znaków w obrębie
danego pola:

```bash
mvn sca-fix:apply -DscaFix.workspace=20261212.1 \
  -DscaFix.skipLibraries=org.legacy:*,org.example:*:3.*
```

Przykłady dopasowania:

- `org.legacy` — wszystkie artefakty z grupy `org.legacy`;
- `org.springframework.*:*` — grupy zaczynające się od `org.springframework.`;
- `org.example:*-api` — artefakty kończące się na `-api`;
- `org.example:library:3.*` — wersje zaczynające się od `3.`;
- `org.example:library:3.12.4` — wyłącznie dokładna wersja `3.12.4`;
- `org.example:library:*beta*` — wersje zawierające `beta`.

Brak `*` w trzecim polu oznacza dokładne dopasowanie wersji. Nie ma
automatycznego dopasowania prefiksowego, więc `3.` nie zastępuje `3.*`.
Reguła działa podczas `apply` i nie usuwa pozycji z planu; dopasowany `PlanItem`
zostaje pominięty przy modyfikacji plików.

Opcje niezgodne z wybranym goalem podlegają tej samej walidacji co w CLI. Na
przykład `override-review` nie przyjmuje parametrów raportu, a `apply` wymaga
dokładnie jednego źródła planu: `scaFix.plan` albo `scaFix.workspace`.

## Zakres analizy i planowanie ogólne

`scaFix.projects` ogranicza analizę do wskazanych projektów Maven. Wartość jest
listą współrzędnych `groupId:artifactId`, rozdzielaną przecinkami; `*` oznacza
substring, więc przykładowo:

```bash
mvn sca-fix:scan -DscaFix.projects=org.example:api,org.example:worker
mvn sca-fix:scan -DscaFix.projects=org.example:*
```

`scaFix.managedExternalProjects` wskazuje zewnętrzne projekty, które mają być
traktowane jako zarządzane podczas ustalania strategii aktualizacji parentów.
Nie oznacza to, że plugin pobiera lub modyfikuje ich źródła. Przykład:

```bash
mvn sca-fix:scan \\
  -DscaFix.managedExternalProjects=org.springframework.boot:spring-boot-starter-parent,com.example:company-parent
```

`scaFix.updateAll=true` włącza przed zwykłym planowaniem aktualizację wszystkich
kwalifikujących się bezpośrednich zależności, zewnętrznych parentów i importowanych
BOM-ów. Z raportem podatności zmiany są tymczasowo sprawdzane w sandboxie, aby
raport i zwykłe planowanie działały na wyniku aktualizacji ogólnej. Bez raportu
wykonywane jest wyłącznie planowanie `UPDATE_ALL`.

```bash
mvn sca-fix:scan -DscaFix.updateAll=true -DscaFix.updateLevel=MINOR
mvn sca-fix:scan -DscaFix.updateAll=true \\
  -DscaFix.reportSource=file -DscaFix.reportInput=dependency-check-report.json
```

Aktualizacje projektów należących do bieżącego repozytorium są pomijane, ponieważ
ich wersje powinny być zmieniane w źródłach tego repozytorium, a nie w miejscu
odwołania. Wersje zewnętrznych parentów i BOM-ów są wyszukiwane zgodnie z cache'em,
TTL-em i repozytoriami Maven używanymi przez pipeline.

## Apply, commit, branch i push

`scaFix.apply=true` stosuje plan w ramach wybranego goalu. `scaFix.commit=true`
tworzy commit po pomyślnym zastosowaniu zmian. `scaFix.branch` jest opcjonalnym
branchem roboczym. Jeżeli różni się od bieżącego brancha, pipeline usuwa istniejący
lokalny branch o tej nazwie, tworzy go od bieżącej bazy, wykonuje operację i po
zakończeniu wraca na branch bazowy. Bez `scaFix.branch` zmiany są wykonywane na
bieżącym branchu.

`scaFix.push` przyjmuje jedną z wartości:

| Wartość | Wykonanie |
| --- | --- |
| `no-force` | zwykły `git push`; |
| `force` | `git push --force`; |
| `force-with-lease` | `git push --force-with-lease`. |

Wzorzec komunikatu commita można ustawić przez `-DscaFix.commitMessagePattern`.
Obsługuje `${current.date}` (`yyyy-MM-dd`), `${current.time}` (`HH:mm:ss`),
`${current.datetime}`, `${current.branch}`, `${target.branch}`,
`${current.commit}`, `${plan.id}`, `${plan.table}` (alias `${plan}`) oraz
`${plan.list}`. Sekwencje `\n` i `\t` oznaczają odpowiednio nową linię i tabulator.
Pozycje planu w tabeli i liście ograniczają się do faktycznie zastosowanych
(`APPLIED`).

Ustawienie `scaFix.push` automatycznie włącza `apply` i `commit`. Push bez
`scaFix.branch` dotyczy bieżącego brancha, a z `scaFix.branch` — brancha roboczego.
Nie należy łączyć push z `scaFix.ignoreLocalChanges=true`; pipeline blokuje takie
połączenie. W razie niepowodzenia apply, commita lub push pipeline próbuje wycofać
lokalne zmiany i przywrócić branch bazowy.

Przykład przygotowania lub aktualizacji brancha dla pull requesta:

```bash
mvn sca-fix:scan \\
  -DscaFix.reportSource=file \\
  -DscaFix.reportInput=dependency-check-report.json \\
  -DscaFix.branch=security-updates \\
  -DscaFix.push=force-with-lease
```

Ponowne uruchomienie z tym samym `scaFix.branch` odtwarza branch od aktualnej
bazy i publikuje jego bieżący stan, dzięki czemu branch może być aktualizowany
wielokrotnie przed utworzeniem lub aktualizacją pull requesta.

## Generowanie raportu OWASP

```powershell
$env:NVD_API_KEY = "..."
mvn sca-fix:scan -DscaFix.reportSource=owasp -DscaFix.reportOutput=target/scafix/report
```

Plugin generuje raport Dependency-Check i wykorzystuje go do planowania. Klucz
NVD można przekazać również bezpośrednio przez `-DscaFix.nvdApiKey=...`; ze
względu na poufność zalecana jest zmienna środowiskowa.

## Konfiguracja w POM-ie

```xml
<plugin>
  <groupId>io.github.slawomir-kisiel</groupId>
  <artifactId>sca-fix-maven-plugin</artifactId>
  <version>0.8.0</version>
  <configuration>
    <mode>up-to-date</mode>
    <reportSource>file</reportSource>
    <reportInput>${project.basedir}/dependency-check-report.json</reportInput>
    <updateLevel>MINOR</updateLevel>
    <customUpdateLevels>org.springframework.boot:*:PATCH,org.apache.*:*:PATCH</customUpdateLevels>
    <cveOverrideCustomUpdateLevels>org.apache:*:PATCH</cveOverrideCustomUpdateLevels>
  </configuration>
</plugin>
```

Do powiązania goalu z lifecycle należy używać wyłącznie goalu analitycznego.
Goal `apply` pozostaje jawną operacją i nie jest automatycznie wiązany z
lifecycle. `up-to-date` zgłasza `MojoFailureException`, gdy aktualizacje nadal
mają status `PLANNED`; awarie wykonania raportowane są jako błędy wykonania
Maven.
### Odrzucanie wersji

Plugin przekazuje `-DscaFix.rejectPatterns` jako globalne reguły w formacie
`groupId:artifactId:versionRegex`. Wildcard `*` działa w dwóch pierwszych
członach, a regex wersji jest sprawdzany przez `Matcher.find()`. Reguły można
wykorzystać do pomijania np. wersji alpha, beta i snapshot:

```text
-DscaFix.rejectPatterns="*:*:(?i)(alfa|beta|snapshot)"
-DscaFix.cveOverrideRejectPatterns="org.example:*:(?i)rc"
```

Reguły `cveOverrideRejectPatterns` są dodatkiem do globalnych reguł i dotyczą
wyłącznie rekomendacji `CVE_OVERRIDE`.
