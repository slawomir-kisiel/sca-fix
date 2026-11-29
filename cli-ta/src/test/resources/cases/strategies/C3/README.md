# C3 — przypadek planowania

## Cel przypadku

Podatna biblioteka pochodzi z zewnętrznego konsumenta, a jej wersją zarządza dependencyManagement tego konsumenta. To źródło jest obce i nieedytowalne, więc oczekiwany plan lokalnie wymusza bezpieczną wersję.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.app:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>scafixfixture.app</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.external</groupId>
      <artifactId>consumer-c3</artifactId>
      <version>1.0.0</version>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

**[artefakt Maven scafixfixture.external:consumer-c3:1.0.0](maven-repository/scafixfixture/external/consumer-c3/1.0.0/consumer-c3-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>consumer-c3</artifactId>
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
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](../../../configurations/scan-minor.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1001

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.app:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/consumer-c3/1.0.0/consumer-c3-1.0.0.pom](maven-repository/scafixfixture/external/consumer-c3/1.0.0/consumer-c3-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- CVE_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml); property cve-override.scafixfixture.vulnerable.vulnerable-library.
- Plan nie zawiera ostrzeżeń ani błędów.
