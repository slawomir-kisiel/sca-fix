# MGT5 — przypadek planowania

## Cel przypadku

Zarządzany parent repozytorium podaje literalną wersję biblioteki w dependencyManagement, a aplikacja dziedziczy to zarządzanie. Plan powinien zmienić deklarację dependencyManagement w zarządzanym parentcie.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[app/pom.xml — scafixfixture.local:app:1.0.0](repository/app/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.local</groupId>
    <artifactId>managed-parent-mgt5</artifactId>
    <version>1.0.0</version>
    <relativePath>../pom.xml</relativePath>
  </parent>
  <groupId>scafixfixture.local</groupId>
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

**[pom.xml — scafixfixture.local:managed-parent-mgt5:1.0.0](repository/pom.xml)**

```xml
<project>
  <groupId>scafixfixture.local</groupId>
  <artifactId>managed-parent-mgt5</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <modules>
    <module>app</module>
  </modules>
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

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](../../../configurations/scan-minor.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1001

POM-y repozytorium:
- [app/pom.xml](repository/app/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.
- [pom.xml](repository/pom.xml) — scafixfixture.local:managed-parent-mgt5; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.1.0/vulnerable-library-1.1.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- DEPENDENCY_MANAGEMENT dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [pom.xml](repository/pom.xml).
- Plan nie zawiera ostrzeżeń ani błędów.
