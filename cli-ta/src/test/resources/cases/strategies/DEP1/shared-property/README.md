# DEP1/shared-property — przypadek planowania

## Cel przypadku

Dwie biblioteki — podatna i pomocnicza — korzystają z jednego property. Plan powinien dobrać wspólną bezpieczną wersję i uwzględnić obie biblioteki jako affectedLibraries, aby zachować zgodność wspólnego zarządzania wersją.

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
  <dependencyManagement>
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
  </dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <type>pom</type>
    </dependency>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-helper</artifactId>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1102
- scafixfixture.vulnerable:vulnerable-helper:1.2.0 — CVE-2026-1103

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-helper/1.2.0/vulnerable-helper-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-helper/1.2.0/vulnerable-helper-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-helper/1.3.0/vulnerable-helper-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-helper/1.3.0/vulnerable-helper-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-helper/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-helper/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- PROPERTY dla scafixfixture.vulnerable:vulnerable-helper: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml); property shared.version.
- Plan nie zawiera ostrzeżeń ani błędów.
