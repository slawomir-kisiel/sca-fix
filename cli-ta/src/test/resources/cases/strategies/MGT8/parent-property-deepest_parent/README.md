# MGT8/parent-property-deepest_parent — przypadek CLI-TA

Fixture weryfikuje przesunięcie celu z `DEEPEST_COMMON_PARENT` do
`DEEPEST_PARENT`.

Łańcuch ma postać `P → G → X → A → B`, gdzie `G` jest parentem zewnętrznym,
a `X`, `A` i `B` należą do bieżącego repozytorium. Podatna biblioteka jest
używana w `B`, a jej wersja jest zarządzana przez zewnętrzny parent.

Źródło wersji jest rozpoznane jako property z zewnętrznego parenta. Przy
strategii `DEEPEST_PARENT` property zostaje dodane w POM-ie
`deepest-parent`, czyli w ostatnim lokalnym projekcie przed granicą
zewnętrzną. Plan zawiera jedną pozycję `PARENT_PROPERTY_OVERRIDE` dla tego
projektu.
