# PAR3 — przypadek planowania

## Cel przypadku

Podatna zależność jest deklarowana w dependencies zewnętrznego parenta. Fixture bazowy sprawdza fallback do CVE override; podprzypadki sprawdzają najpierw próbę aktualizacji parenta, a następnie wynik ponownego planowania.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.external:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>parent-par3</artifactId>
    <version>1.0.0</version>
    <relativePath />
  </parent>
  <groupId>scafixfixture.external</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
</project>
```

**[artefakt Maven scafixfixture.external:parent-par3:1.0.0](maven-repository/scafixfixture/external/parent-par3/1.0.0/parent-par3-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>parent-par3</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <version>1.2.0</version>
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
- [pom.xml](repository/pom.xml) — scafixfixture.external:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/parent-par3/1.0.0/parent-par3-1.0.0.pom](maven-repository/scafixfixture/external/parent-par3/1.0.0/parent-par3-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.external/parent-par3/versions.json](versions-cache/scafixfixture.external/parent-par3/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- CVE_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml); property cve-override.scafixfixture.vulnerable.vulnerable-library.
- Plan nie zawiera ostrzeżeń ani błędów.

## Warianty

- [parent-upgrade-fallback](parent-upgrade-fallback/README.md) — osobny fixture wariantowy.
- [parent-upgrade-success](parent-upgrade-success/README.md) — osobny fixture wariantowy.
