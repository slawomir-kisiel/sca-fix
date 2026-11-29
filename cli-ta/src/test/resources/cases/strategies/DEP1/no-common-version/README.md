# DEP1/no-common-version — przypadek planowania

## Cel przypadku

Podatna biblioteka i biblioteka pomocnicza używają wspólnego property, ale ich dostępne wersje nie mają wspólnej bezpiecznej wersji w wymaganym zakresie aktualizacji. Plan nie powinien aktualizować tylko jednej z nich.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.local:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>scafixfixture.local</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <properties>
    <shared.version>1.2.0</shared.version>
  </properties>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <version>${shared.version}</version>
      <type>pom</type>
    </dependency>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-helper</artifactId>
      <version>${shared.version}</version>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1106
- scafixfixture.vulnerable:vulnerable-helper:1.2.0 — CVE-2026-1107

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-helper/1.2.0/vulnerable-helper-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-helper/1.2.0/vulnerable-helper-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-helper/1.4.0/vulnerable-helper-1.4.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-helper/1.4.0/vulnerable-helper-1.4.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-helper/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-helper/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- Plan nie zawiera pozycji aktualizacji.
- Ostrzeżenie NO_COMMON_SAFE_VERSION: property=shared.version source=pom.xml affectedLibraries=[scafixfixture.vulnerable:vulnerable-helper:1.2.0, scafixfixture.vulnerable:vulnerable-library:1.2.0]
