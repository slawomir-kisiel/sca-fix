# MGT8/parent-property-deepest_parent — przypadek CLI-TA

Fixture weryfikuje przesunięcie celu z `DEEPEST_COMMON_PARENT` do
`DEEPEST_PARENT`.

Łańcuch ma postać `P → G → X → A → B`, gdzie `G` jest parentem zewnętrznym,
a `X`, `A` i `B` należą do bieżącego repozytorium. Podatna biblioteka jest
używana w `B`, a jej wersja jest zarządzana przez zewnętrzny parent.

Niezależnie od tego, czy źródło wersji jest rozpoznane jako property override,
czy jako zewnętrzna deklaracja obsługiwana przez `CVE_OVERRIDE`, oczekiwany
cel zmiany znajduje się w POM-ie `X`, czyli w ostatnim lokalnym projekcie
przed granicą zewnętrzną. W tym fixture źródło jest reprezentowane jako
`CVE_OVERRIDE`, a plan potwierdza wybór projektu `X`.
