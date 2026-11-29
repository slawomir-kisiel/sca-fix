# MGT8/parent-property-project — przypadek planowania

## Cel przypadku

Dwie analizowane aplikacje dziedziczą zarządzanie z zewnętrznego parenta i korzystają z tego samego podatnego artefaktu. Przy strategii PROJECT każdy projekt otrzymuje własny override property, więc plan zawiera dwie pozycje PARENT_PROPERTY_OVERRIDE.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[app-one/pom.xml — scafixfixture.local:app-one:1.0.0](repository/app-one/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.local</groupId>
    <artifactId>common-parent</artifactId>
    <version>1.0.0</version>
    <relativePath>../pom.xml</relativePath>
  </parent>
  <groupId>scafixfixture.local</groupId>
  <artifactId>app-one</artifactId>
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

**[app-two/pom.xml — scafixfixture.local:app-two:1.0.0](repository/app-two/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.local</groupId>
    <artifactId>common-parent</artifactId>
    <version>1.0.0</version>
    <relativePath>../pom.xml</relativePath>
  </parent>
  <groupId>scafixfixture.local</groupId>
  <artifactId>app-two</artifactId>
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

**[pom.xml — scafixfixture.local:common-parent:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>external-managed-parent</artifactId>
    <version>1.0.0</version>
    <relativePath/>
  </parent>
  <groupId>scafixfixture.local</groupId>
  <artifactId>common-parent</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <modules>
    <module>app-one</module>
    <module>app-two</module>
  </modules>
</project>
```

**[artefakt Maven scafixfixture.external:external-managed-parent:1.0.0](maven-repository/scafixfixture/external/external-managed-parent/1.0.0/external-managed-parent-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>external-managed-parent</artifactId>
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

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- scafixfixture.vulnerable:vulnerable-library:1.2.0 — CVE-2026-1104

POM-y repozytorium:
- [app-one/pom.xml](repository/app-one/pom.xml) — scafixfixture.local:app-one; źródłowy POM projektu lub parenta.
- [app-two/pom.xml](repository/app-two/pom.xml) — scafixfixture.local:app-two; źródłowy POM projektu lub parenta.
- [pom.xml](repository/pom.xml) — scafixfixture.local:common-parent; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/external-managed-parent/1.0.0/external-managed-parent-1.0.0.pom](maven-repository/scafixfixture/external/external-managed-parent/1.0.0/external-managed-parent-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- PARENT_PROPERTY_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [app-one/pom.xml](repository/app-one/pom.xml); property library.version.
- PARENT_PROPERTY_OVERRIDE dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.3.0 w POM-ie [app-two/pom.xml](repository/app-two/pom.xml); property library.version.
- Plan nie zawiera ostrzeżeń ani błędów.
