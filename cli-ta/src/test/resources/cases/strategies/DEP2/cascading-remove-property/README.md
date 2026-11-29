# DEP2/cascading-remove-property — przypadek planowania

## Cel przypadku

Aplikacja i zarządzany parent mają tę samą lokalną wartość property, które nadpisuje wartość z zewnętrznego parenta. Review usuwa property kolejno od aplikacji w górę i po każdej zmianie weryfikuje effective POM; oba lokalne wystąpienia mają zostać usunięte.

## Uproszczona struktura POM-ów

Poniższe fragmenty pochodzą z POM-ów tego fixture’u. Pokazują tylko elementy wpływające na źródło wersji; pominięto między innymi modelVersion, build i pozostałe metadane.

**[app/pom.xml — scafixfixture.local:app:1.0.0](repository/app/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.local</groupId>
    <artifactId>cascade-parent</artifactId>
    <version>1.0.0</version>
    <relativePath>../pom.xml</relativePath>
  </parent>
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

**[pom.xml — scafixfixture.local:cascade-parent:1.0.0](repository/pom.xml)**

```xml
<project>
  <parent>
    <groupId>scafixfixture.external</groupId>
    <artifactId>external-cascade-parent</artifactId>
    <version>1.0.0</version>
    <relativePath/>
  </parent>
  <groupId>scafixfixture.local</groupId>
  <artifactId>cascade-parent</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
  <modules>
    <module>app</module>
  </modules>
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
    </dependencies>
  </dependencyManagement>
</project>
```

**[artefakt Maven scafixfixture.external:external-cascade-parent:1.0.0](maven-repository/scafixfixture/external/external-cascade-parent/1.0.0/external-cascade-parent-1.0.0.pom)**

```xml
<project>
  <groupId>scafixfixture.external</groupId>
  <artifactId>external-cascade-parent</artifactId>
  <version>1.0.0</version>
  <packaging>pom</packaging>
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
    </dependencies>
  </dependencyManagement>
</project>
```

## Wejście i użyte artefakty

- Manifest: [case.json](case.json); konfiguracja CLI: [plik konfiguracji](configuration.json).
- Raport wejściowy: [report.json](report.json) zawiera:
- Raport nie zawiera pozycji podatnych.

POM-y repozytorium:
- [app/pom.xml](repository/app/pom.xml) — scafixfixture.local:app; źródłowy POM projektu lub parenta.
- [pom.xml](repository/pom.xml) — scafixfixture.local:cascade-parent; źródłowy POM projektu lub parenta.

Lokalne artefakty testowe Maven:
- [scafixfixture/external/external-cascade-parent/1.0.0/external-cascade-parent-1.0.0.pom](maven-repository/scafixfixture/external/external-cascade-parent/1.0.0/external-cascade-parent-1.0.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.2.0/vulnerable-library-1.2.0.pom) — testowe metadane artefaktu używane przez Maven.
- [scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom](maven-repository/scafixfixture/vulnerable/vulnerable-library/1.3.0/vulnerable-library-1.3.0.pom) — testowe metadane artefaktu używane przez Maven.

Cache wersji używany do deterministycznego wyboru celu:
- [scafixfixture.vulnerable/vulnerable-library/versions.json](versions-cache/scafixfixture.vulnerable/vulnerable-library/versions.json) — przypięte wersje/rekomendacje używane w planowaniu.

- Oczekiwany plan: [expected-plan.json](expected-plan.json).

## Przewidywany wynik

- REMOVE_PROPERTY dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.2.0 w POM-ie [app/pom.xml](repository/app/pom.xml); property shared.version.
- REMOVE_PROPERTY dla scafixfixture.vulnerable:vulnerable-library: 1.2.0 → 1.2.0 w POM-ie [pom.xml](repository/pom.xml); property shared.version.
- Ostrzeżenie PARENT_PROPERTY_OVERRIDE_REDUNDANT: projectId=scafixfixture.local:app:1.0.0 property=shared.version versionBefore=1.2.0 versionAfter=1.2.0 strategy=REMOVE_PROPERTY
- Ostrzeżenie PARENT_PROPERTY_OVERRIDE_REDUNDANT: projectId=scafixfixture.local:cascade-parent:1.0.0 property=shared.version versionBefore=1.2.0 versionAfter=1.2.0 strategy=REMOVE_PROPERTY
