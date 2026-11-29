# BOM1 — aktualizacja importowanego BOM-u

## Cel przypadku

Podatna biblioteka jest zarządzana przez zewnętrzny BOM importowany w lokalnym POM-ie. Wersja BOM-u
jest wskazana przez lokalne property. Test sprawdza, czy CLI rozpoznaje pochodzenie wersji po
rozwinięciu importu w `effective-pom`, proponuje `UPGRADE_PARENT`, tymczasowo podnosi property,
regeneruje efektywny model i ponawia planowanie.

## Uproszczona struktura POM-ów

```text
A (projekt analizowany)
  property platform.version = 1.0.0
  import scafixfixture.external:platform-bom:${platform.version}
  dependency scafixfixture.vulnerable:vulnerable-library

platform-bom:1.0.0 -> vulnerable-library:1.2.0 (wersja podatna)
platform-bom:1.1.0 -> vulnerable-library:1.3.0 (wersja bezpieczna)
```

## Artefakty wejściowe

- Źródłowy projekt: [repository/pom.xml](repository/pom.xml).
- Raport podatności: [report.json](report.json).
- Importowane BOM-y: [platform-bom 1.0.0](maven-repository/scafixfixture/external/platform-bom/1.0.0/platform-bom-1.0.0.pom) i [1.1.0](maven-repository/scafixfixture/external/platform-bom/1.1.0/platform-bom-1.1.0.pom).
- Wersje dostępne dla planera: [cache BOM-u](versions-cache/scafixfixture/external/platform-bom/versions.json) oraz [cache biblioteki](versions-cache/scafixfixture/vulnerable/vulnerable-library/versions.json).

## Przewidywany wynik

Plan zawiera jedną pozycję `UPGRADE_PARENT` dla `scafixfixture.external:platform-bom`, z aktualizacją
`1.0.0` → `1.1.0`, edytującą `platform.version` w [POM-ie projektu](repository/pom.xml). Symulacja
po zmianie property uzyskuje bibliotekę w wersji `1.3.0`, więc wynik nie dodaje osobnego CVE override.
Test weryfikuje też, że tymczasowa zmiana została przywrócona i repozytorium fixture pozostaje czyste.
