# MGT8 — przypadek planowania

## Cel przypadku

Wersję zależności zarządza property zewnętrznego parenta, a w analizowanym projekcie nie ma kolidującego property dla innej biblioteki. Plan ma dodać lokalny PARENT_PROPERTY_OVERRIDE; podprzypadki porównują lokalizację PROJECT i DEEPEST_COMMON_PARENT.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.external:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>parent-mgt8</artifactId>
    <version>1.0.0</version>
    <relativePath />
  </parent>
  <groupId>scafixfixture.external</groupId>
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

**[artefakt Maven scafixfixture.external:parent-mgt8:1.0.0](maven-repository/scafixfixture/external/parent-mgt8/1.0.0/parent-mgt8-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>parent-mgt8</artifactId>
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
- [scafixfixture/external/parent-mgt8/1.0.0/parent-mgt8-1.0.0.pom](maven-repository/scafixfixture/external/parent-mgt8/1.0.0/parent-mgt8-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.external/parent-mgt8/versions.json](versions-cache/scafixfixture.external/parent-mgt8/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- PARENT_PROPERTY_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml); property library.version.
- Plan nie zawiera ostrzeżeń ani błędów.

## Warianty

- [deepest-common-no-common](deepest-common-no-common/README.md) — osobny fixture wariantowy.
- [parent-property-deepest_common_parent](parent-property-deepest_common_parent/README.md) — osobny fixture wariantowy.
- [parent-property-project](parent-property-project/README.md) — osobny fixture wariantowy.
