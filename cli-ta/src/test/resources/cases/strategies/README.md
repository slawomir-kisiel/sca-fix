# Przypadki testowe strategii planowania

Ten dokument jest indeksem fixture’ów testów akceptacyjnych planowania. Szczegółowe uproszczone POM-y, artefakty wejściowe i przewidywane wyniki są opisane w README poszczególnych przypadków.

## Macierz strategii

Legenda: **A** – analizowany projekt; **C** – obcy projekt będący zależnością A; **G** – projekt parent/BOM zarządzany w repozytorium; **P** – zewnętrzny parent; **ID** – `groupId:artifactId` podatnej biblioteki oraz nazwa property sterującego wersją.

| Miejsce wersji / wariant | Podatne dependency w A | Podatne dependency w C | Uwagi |
|---|---|---|---|
| Literalna wersja w `A/dependencies` | `DIRECT_DEPENDENCY` w A | — | Fixture: `DIRECT_DEPENDENCY` |
| `DEP1`: property w A, bez dopasowania property w G/P | `PROPERTY` w A | — | |
| `DEP2`: property w A i G, zgodne ID | `PROPERTY` w G + `REMOVE_PROPERTY` w A | — | |
| `DEP3`: property w A i P, zgodne ID | `PARENT_PROPERTY_OVERRIDE` według parametru | — | |
| `DEP4`: property tylko w G, zgodne ID | `PROPERTY` w G | — | |
| `DEP5`: property tylko w P, zgodne ID | `UPGRADE_PARENT` → ponowne planowanie → `PARENT_PROPERTY_OVERRIDE` jako fallback | — | |
| `PAR1`: dziedziczona literalna zależność w `G/dependencies` | `DIRECT_DEPENDENCY` w G | — | |
| `PAR2`: dziedziczona zależność w G używa property | `PROPERTY` w G | — | |
| `PAR3`: dziedziczona literalna zależność w `P/dependencies` | `UPGRADE_PARENT` → ponowne planowanie → `CVE_OVERRIDE` w A jako fallback | — | |
| `PAR4`: dziedziczona zależność w P używa property | `UPGRADE_PARENT` → ponowne planowanie → `PARENT_PROPERTY_OVERRIDE` jako fallback | — | |
| `MGT1`: literalna wersja w `A/dependencyManagement` | `DEPENDENCY_MANAGEMENT` w A | `DEPENDENCY_MANAGEMENT` w A | |
| `MGT2`: property w `A/dependencyManagement`, bez dopasowania w G/P | `PROPERTY` w A | `PROPERTY` w A | |
| `MGT3`: property w A i G, zgodne ID | `PROPERTY` w G + `REMOVE_PROPERTY` w A | Tak samo | Po zmianie przypadek odpowiada `MGT7` |
| `MGT4`: property w A i P, zgodne ID | `PARENT_PROPERTY_OVERRIDE` według parametru | Tak samo | |
| `MGT5`: literalna wersja zarządzana w G | `DEPENDENCY_MANAGEMENT` w G | `DEPENDENCY_MANAGEMENT` w G | |
| `MGT6`: literalna wersja zarządzana w P | `CVE_OVERRIDE` w A | `CVE_OVERRIDE` w A | |
| `BOM1`: wersja zależności pochodzi z importowanego BOM-u | `UPGRADE_PARENT` dla BOM-u → regeneracja effective POM → ponowne planowanie | Tak samo dla managed dependency | Import jest odczytywany ze źródłowego POM-u; effective POM zawiera rozwinięte zależności |
| `MGT7`: property zarządzane w G | `PROPERTY` w G | `PROPERTY` w G | |
| `MGT8`: property zewnętrznego P, bez konfliktu ID w A | `PARENT_PROPERTY_OVERRIDE` według parametru | Tak samo | Po override ponownie ustalić źródło wersji |
| `MGT9`: property P koliduje z innym ID property w A | `CVE_OVERRIDE` w A | `CVE_OVERRIDE` w A | Dodać ostrzeżenie o konflikcie properties |
| `C1`: C podaje literalną wersję | — | `CVE_OVERRIDE` w A | |
| `C2`: C używa property nieużywanego w A | — | `CVE_OVERRIDE` w A | Nie nadpisywać property z obcego projektu |
| `C3`: pozostałe źródła wersji w C | — | `CVE_OVERRIDE` w A | |

W `PARENT_PROPERTY_OVERRIDE` parametr `--parent-property-override-strategy` określa miejsce override’u: `DEEPEST_PARENT` (domyślnie), `DEEPEST_COMMON_PARENT` albo `PROJECT`. `DEEPEST_PARENT` wybiera ostatni lokalny projekt przed zewnętrzną granicą źródła wersji, a `DEEPEST_COMMON_PARENT` rozstrzyga graf dziedziczenia i importowania BOM-ów dla wspólnego lokalnego rodzica. Rozłączne gałęzie mogą otrzymać oddzielne override’y.

## Katalog fixture’ów

Każdy link prowadzi do README przypadku, zawierającego cel, uproszczoną strukturę POM-ów, wykorzystywane artefakty oraz przewidywany wynik.

| Przypadek | Krótki opis | Dokumentacja |
|---|---|---|
| `DIRECT_DEPENDENCY` | Literalna wersja podatnej zależności bezpośredniej w A. | [README](DIRECT_DEPENDENCY/README.md) |
| `DEP1` | Property zależności bezpośredniej zdefiniowane tylko lokalnie w A. | [README](DEP1/README.md) |
| `DEP1/no-common-version` | Wiele wystąpień nie ma wspólnego źródła wersji. | [README](DEP1/no-common-version/README.md) |
| `DEP1/shared-property` | Wystąpienia dzielą property, więc aktualizacja obejmuje wszystkie zależności sterowane tą wartością. | [README](DEP1/shared-property/README.md) |
| `DEP1/unsupported-source` | Źródło wersji nie może zostać bezpiecznie zmodyfikowane. | [README](DEP1/unsupported-source/README.md) |
| `DEP2` | Lokalne property koliduje z property parenta zarządzanego w repozytorium. | [README](DEP2/README.md) |
| `DEP2/cascading-remove-property` | Usuwanie lokalnych kopii property jest weryfikowane kolejno w łańcuchu parentów. | [README](DEP2/cascading-remove-property/README.md) |
| `DEP3` | Lokalne property ma tę samą tożsamość co property zewnętrznego parenta. | [README](DEP3/README.md) |
| `DEP4` | Bezpośrednia zależność używa property z parenta zarządzanego w repozytorium. | [README](DEP4/README.md) |
| `DEP5` | Bezpośrednia zależność używa property z zewnętrznego parenta. | [README](DEP5/README.md) |
| `PAR1` | Literalna zależność jest dziedziczona z parenta zarządzanego w repozytorium. | [README](PAR1/README.md) |
| `PAR2` | Dziedziczona zależność w parentcie repozytoryjnym korzysta z property. | [README](PAR2/README.md) |
| `PAR3` | Literalna zależność pochodzi z zewnętrznego parenta. | [README](PAR3/README.md) |
| `PAR3/parent-upgrade-success` | Aktualizacja zewnętrznego parenta rozwiązuje podatną zależność. | [README](PAR3/parent-upgrade-success/README.md) |
| `PAR3/parent-upgrade-fallback` | Po nieskutecznej aktualizacji parenta plan przechodzi do fallbacku. | [README](PAR3/parent-upgrade-fallback/README.md) |
| `PAR4` | Zależność w zewnętrznym parentcie ma wersję sterowaną property. | [README](PAR4/README.md) |
| `BOM1` | Zależność pochodzi z importowanego BOM-u, którego wersja jest sterowana lokalnym property; plan aktualizuje BOM i ponawia planowanie. | [README](BOM1/README.md) |
| `MGT1` | Literalne zarządzanie wersją w `A/dependencyManagement`. | [README](MGT1/README.md) |
| `MGT2` | Wersja w lokalnym `dependencyManagement` jest sterowana property A. | [README](MGT2/README.md) |
| `MGT3` | Property lokalne i repozytoryjnego parenta opisują ten sam ID. | [README](MGT3/README.md) |
| `MGT4` | Property lokalne i zewnętrznego parenta opisują ten sam ID. | [README](MGT4/README.md) |
| `MGT5` | Literalne zarządzanie wersją w repozytoryjnym parentcie. | [README](MGT5/README.md) |
| `MGT6` | Literalne zarządzanie wersją w zewnętrznym parentcie. | [README](MGT6/README.md) |
| `MGT7` | Repozytoryjny parent zarządza wersją przez property. | [README](MGT7/README.md) |
| `MGT8` | Property zewnętrznego parenta bez konfliktu ID w A. | [README](MGT8/README.md) |
| `MGT8/parent-property-project` | Override property trafia do analizowanego projektu (`PROJECT`). | [README](MGT8/parent-property-project/README.md) |
| `MGT8/parent-property-deepest_common_parent` | Override trafia do najgłębszego wspólnego projektu repozytoryjnego. | [README](MGT8/parent-property-deepest_common_parent/README.md) |
| `MGT8/deepest-common-no-common` | Rozłączne gałęzie dostają oddzielne override’y, gdy brak wspólnego parenta. | [README](MGT8/deepest-common-no-common/README.md) |
| `MGT9` | Property parenta koliduje z innym property w A. | [README](MGT9/README.md) |
| `C1` | Obcy projekt C podaje wersję podatnej biblioteki literalnie. | [README](C1/README.md) |
| `C2` | Obcy projekt C używa własnego property, którego A nie wykorzystuje. | [README](C2/README.md) |
| `C3` | Obcy projekt C używa innego/nieobsłużonego źródła wersji. | [README](C3/README.md) |
