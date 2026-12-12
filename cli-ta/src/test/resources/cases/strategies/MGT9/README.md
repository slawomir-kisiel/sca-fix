# MGT9 — przypadek planowania

## Cel przypadku

Property odziedziczone z zewnętrznego parenta steruje podatną biblioteką i inną biblioteką, natomiast lokalny projekt ma własne property o tej samej nazwie dla innego artefaktu. Konflikt tożsamości blokuje bezpieczną wspólną zmianę; oczekiwane jest ostrzeżenie i brak błędnego planu aktualizacji.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.external:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>parent-mgt9</artifactId>
    <version>1.0.0</version>
    <relativePath />
  </parent>
  <groupId>scafixfixture.external</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <properties>
    <library.version>1.2.0</library.version>
  </properties>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>scafixfixture.other</groupId>
        <artifactId>other-library</artifactId>
        <version>${library.version}</version>
        <type>pom</type>
      </dependency>
    </dependencies>
  </dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

**[artefakt Maven scafixfixture.external:parent-mgt9:1.0.0](maven-repository/scafixfixture/external/parent-mgt9/1.0.0/parent-mgt9-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>parent-mgt9</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <properties>
    <library.version>1.2.0</library.version>
  </properties>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>scafixfixture.vulnerable</groupId>
        <artifactId>vulnerable-library</artifactId>
        <version>${library.version}</version>
        <type>pom</type>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](../../../configurations/scan-minor.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1001

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.external:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/parent-mgt9/1.0.0/parent-mgt9-1.0.0.pom](maven-repository/scafixfixture/external/parent-mgt9/1.0.0/parent-mgt9-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.external/parent-mgt9/versions.json](versions-cache/scafixfixture.external/parent-mgt9/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.other/other-library/versions.json](versions-cache/scafixfixture.other/other-library/versions.json) — cache drugiej biblioteki zarządzanej przez wspólne property; brak nowszej wersji pozwala jednoznacznie sprawdzić ostrzeżenie.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- Plan nie zawiera pozycji aktualizacji.
- Ostrzeżenie NO_COMMON_SAFE_VERSION: property=library.version source=scafixfixture.external:parent-mgt9 affectedLibraries=[scafixfixture.other:other-library:1.2.0, scafixfixture.vulnerable:vulnerable-library:1.2.0]. `vulnerable-library` ma nowszą wersję, ale `other-library` jej nie ma, więc nie istnieje wspólna bezpieczna wersja property.
