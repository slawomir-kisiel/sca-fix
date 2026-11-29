# DEP1 — przypadek planowania

## Cel przypadku

Projekt aplikacji deklaruje podatną zależność bezpośrednio, a jej wersję pobiera z lokalnego property. Parent nie definiuje konkurencyjnego property skojarzonego z tą biblioteką; plan powinien zaktualizować property w POM-ie aplikacji.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[app/pom.xml — scafixfixture.local:app:1.0.0](repository/app/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.local</groupId>
    <artifactId>managed-parent-dep1</artifactId>
    <version>1.0.0</version>
    <relativePath>../pom.xml</relativePath>
  </parent>
  <groupId>scafixfixture.local</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <properties>
    <library.version>1.2.0</library.version>
  </properties>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <version>${library.version}</version>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

**[pom.xml — scafixfixture.local:managed-parent-dep1:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>scafixfixture.local</groupId>
  <artifactId>managed-parent-dep1</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <modules>
    <module>app</module>
  </modules>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](../../../configurations/scan-minor.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1001

POM-y repozytorium:
- [app/pom.xml](repository/app/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.
- [pom.xml](repository/pom.xml) — scafixfixture.local:managed-parent-dep1; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- PROPERTY dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [app/pom.xml](repository/app/pom.xml); property library.version.
- Plan nie zawiera ostrzeżeń ani błędów.

## Warianty

- [no-common-version](no-common-version/README.md) — osobny fixture wariantowy.
- [shared-property](shared-property/README.md) — osobny fixture wariantowy.
- [unsupported-source](unsupported-source/README.md) — osobny fixture wariantowy.
