# PAR3/parent-upgrade-fallback — przypadek planowania

## Cel przypadku

Plan najpierw podbija zewnętrznego parenta, ale nowa wersja nadal nie zapewnia wymaganej aktualizacji podatnej biblioteki. Po symulacji należy dodać lokalny CVE override jako fallback.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.app:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>parent-parent-upgrade-fallback</artifactId>
    <version>1.0.0</version>
    <relativePath/>
  </parent>
  <groupId>scafixfixture.app</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

**[artefakt Maven scafixfixture.external:parent-parent-upgrade-fallback:1.0.0](maven-repository/scafixfixture/external/parent-parent-upgrade-fallback/1.0.0/parent-parent-upgrade-fallback-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>parent-parent-upgrade-fallback</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>scafixfixture.vulnerable</groupId>
        <artifactId>vulnerable-library</artifactId>
        <version>1.2.0</version>
        <type>pom</type>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
```

**[artefakt Maven scafixfixture.external:parent-parent-upgrade-fallback:1.1.0](maven-repository/scafixfixture/external/parent-parent-upgrade-fallback/1.1.0/parent-parent-upgrade-fallback-1.1.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>parent-parent-upgrade-fallback</artifactId>
  <version>1.1.0</version>
  <packaging>pom</packaging>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>scafixfixture.vulnerable</groupId>
        <artifactId>vulnerable-library</artifactId>
        <version>1.2.0</version>
        <type>pom</type>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1101

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.app:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/parent-parent-upgrade-fallback/1.0.0/parent-parent-upgrade-fallback-1.0.0.pom](maven-repository/scafixfixture/external/parent-parent-upgrade-fallback/1.0.0/parent-parent-upgrade-fallback-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/external/parent-parent-upgrade-fallback/1.1.0/parent-parent-upgrade-fallback-1.1.0.pom](maven-repository/scafixfixture/external/parent-parent-upgrade-fallback/1.1.0/parent-parent-upgrade-fallback-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.external/parent-parent-upgrade-fallback/versions.json](versions-cache/scafixfixture.external/parent-parent-upgrade-fallback/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- UPGRADE_PARENT dla scafixfixture.external:parent-parent-upgrade-fallback: 1.0.0 → 1.1.0 w POM-ie [pom.xml](repository/pom.xml).
- CVE_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml); property cve-override.scafixfixture.vulnerable.vulnerable-library.
- Plan nie zawiera ostrzeżeń ani błędów.
