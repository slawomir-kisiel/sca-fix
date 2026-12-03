# SCA-fix Maven Plugin

Plugin uruchamia wspólny pipeline SCA-fix bezpośrednio z Maven. Cele analizujące
korzystają z runtime CLI i modułu `core`; nie zawierają osobnej implementacji
planowania.

## Cele

| Goal | Działanie |
| --- | --- |
| `scan` | Analiza raportu i przygotowanie planu; obsługuje źródło `file` lub `owasp`. |
| `upgrade` | Plan ogólnej aktualizacji z wersjonowanych deklaracji źródłowych POM-ów. |
| `override-review` | Analiza Maven i przegląd override'ów bez raportu. |
| `apply` | Jawne zastosowanie planu wskazanego przez `scaFix.plan` albo `scaFix.workspace`. |
| `help` | Wyświetlenie tej samej pomocy co `sca-fix-cli --help`. |

`upgrade` zapisuje plan bez raportu podatności. Wspólne lokalne properties są
grupowane w jedną zmianę. Zmiana zewnętrznego parenta lub importowanego BOM-u jest
pomijana z warningiem do czasu obsługi jej symulacji effective POM-u.

Uruchom goal bezpośrednio przez pełne współrzędne pluginu albo po jego
zainstalowaniu przez lokalny prefix:

```bash
mvn pl.sca:sca-fix-maven-plugin:0.2.0:scan -DscaFix.reportSource=file -DscaFix.reportInput=report.json
mvn sca-fix:override-review
mvn sca-fix:upgrade -DscaFix.updateLevel=MINOR
mvn sca-fix:help
```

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
właściwości używają camelCase; listy pozostają rozdzielane przecinkami.

| Opcja CLI | Właściwość Maven | Uwagi |
| --- | --- | --- |
| `--config` | `scaFix.config` | Plik konfiguracji JSON. |
| `--repository` | `scaFix.repository` | Domyślnie katalog bazowy projektu Maven. |
| `--projects` | `scaFix.projects` | Lista `groupId:artifactId` lub `*`. |
| `--properties` | `scaFix.properties` | Alias zakresu zarządzanych projektów dla `upgrade`. |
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
| `--update-level` | `scaFix.updateLevel` | `MAJOR`, `MINOR` albo `PATCH`. |
| `--cve-override-update-level` | `scaFix.cveOverrideUpdateLevel` | Domyślnie `PATCH`. |
| `--custom-update-level` | `scaFix.customUpdateLevels` | Lista reguł `groupId:artifactId:level`; `*` oznacza substring. |
| `--cve-override-custom-update-level` | `scaFix.cveOverrideCustomUpdateLevels` | Reguły poziomu używane wyłącznie dla `CVE_OVERRIDE`. |
| `--update-level-pattern` | `scaFix.updateLevelPatterns` | Regex zgodności pełnej wersji biblioteki. |
| `--cve-override-update-level-pattern` | `scaFix.cveOverrideUpdateLevelPatterns` | Regex zgodności pełnej wersji używany wyłącznie dla `CVE_OVERRIDE`. |
| `--parent-property-override-strategy` | `scaFix.parentPropertyOverrideStrategy` | Domyślnie `PROJECT`. |
| `--ambiguous-strategy` | `scaFix.ambiguousStrategy` | Domyślnie `COMMON_SOURCE`. |
| `--version-info-ttl` | `scaFix.versionInfoTtl` | Domyślnie `R1d,S10m`. |
| `--threads` | `scaFix.threads` | Dodatnia liczba wątków; domyślnie `1`. |
| `--disable-strategy` | `scaFix.disableStrategy` | Lista strategii wyłączanych przy apply. |
| `--skip` | `scaFix.skip` | Lista bibliotek pomijanych przy apply. |
| `--ignore-local-changes` | `scaFix.ignoreLocalChanges` | Domyślnie `false`; push jest wtedy blokowany. |
| `--apply` | `scaFix.apply` | Automatyczne zastosowanie planu w komendach, które je obsługują. |
| `--commit` | `scaFix.commit` | Commit zmian, gdy obsługuje go wybrany goal. |
| `--push` | `scaFix.push` | Nazwa brancha do push; wymaga commit. |
| `--override-review` | `scaFix.overrideReview` | Dodaje OverrideReview do `scan`. |
| `--verbose` | `scaFix.verbose` | Włącza szczegółowy output poleceń. |
| `--proxy-host` | `scaFix.proxyHost` | Host proxy Maven. |
| `--proxy-port` | `scaFix.proxyPort` | Port proxy Maven. |
| `--proxy-username` | `scaFix.proxyUsername` | Użytkownik proxy. |
| `--proxy-password` | `scaFix.proxyPassword` | Hasło proxy; nie jest logowane. |
| `--help` | goal `help` | Wyświetla pomoc i nie uruchamia pipeline'u. |

Opcje niezgodne z wybranym goalem podlegają tej samej walidacji co w CLI. Na
przykład `override-review` nie przyjmuje parametrów raportu, a `apply` wymaga
dokładnie jednego źródła planu: `scaFix.plan` albo `scaFix.workspace`.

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
  <groupId>pl.sca</groupId>
  <artifactId>sca-fix-maven-plugin</artifactId>
  <version>0.2.0</version>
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
