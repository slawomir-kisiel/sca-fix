# DIRECT_DEPENDENCY — przypadek planowania

## Cel przypadku

Analizowany projekt podaje literalną wersję podatnej biblioteki w dependencies/dependency/version. Nie ma property ani parenta zarządzającego tą deklaracją; oczekiwana jest bezpośrednia aktualizacja wpisu zależności.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — fixtures.scafix:direct-dependency-app:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>fixtures.scafix</groupId>
  <artifactId>direct-dependency-app</artifactId>
  <version>1.0.0</version>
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
- [pom.xml](repository/pom.xml) — fixtures.scafix:direct-dependency-app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- DIRECT_DEPENDENCY dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → wersja zgodna z regexem 1\.3\.\d+ w POM-ie [pom.xml](repository/pom.xml).
- Plan nie zawiera ostrzeżeń ani błędów.
