# DEP1/unsupported-source — przypadek planowania

## Cel przypadku

Wersję zależności zapisano jako złożone wyrażenie łączące dwa properties. Resolver nie może jednoznacznie wskazać jednego property do zmiany; przypadek sprawdza raportowanie nierozpoznanego źródła.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[pom.xml — scafixfixture.local:app:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>scafixfixture.local</groupId>
  <artifactId>app</artifactId>
  <version>1.0.0</version>
  <properties>
    <library.major>1</library.major>
    <library.minor>2</library.minor>
  </properties>
  <dependencies>
    <dependency>
      <groupId>scafixfixture.vulnerable</groupId>
      <artifactId>vulnerable-library</artifactId>
      <version>${library.major}.${library.minor}</version>
      <type>pom</type>
    </dependency>
  </dependencies>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1108

POM-y repozytorium:
- [pom.xml](repository/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- Plan nie zawiera pozycji aktualizacji.
- Ostrzeżenie VERSION_SOURCE_UNRESOLVED: projectId=scafixfixture.local:app:1.0.0 library=scafixfixture.vulnerable:vulnerable-library:1.2.0 reason=COMPLEX_VERSION_EXPRESSION
