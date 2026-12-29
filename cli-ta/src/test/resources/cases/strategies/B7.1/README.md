# B7.1 — Property używane przez dependencyManagement w childzie

`parent-a` definiuje lokalne property `a.version`, natomiast `child-c`
wykorzystuje je w wersji wpisu `dependencyManagement` dla `library-a`.
Wartość property jest nadpisaniem wartości odziedziczonej z `grandparent`.

Raport SCA jest pusty, dlatego test izoluje mechanizm `override-review`.
Po potwierdzeniu, że po usunięciu property `child-c` otrzyma równą lub nowszą
wersję odziedziczoną z parenta, oczekiwane jest:

- `REMOVE_PROPERTY` dla `parent-a/pom.xml` i property `a.version`;
- warning `PARENT_PROPERTY_OVERRIDE_REDUNDANT`;
- brak zmian w `child-c/pom.xml`.

Test sprawdza również, że konsument property może znajdować się w
`dependencyManagement` projektu potomnego, a nie tylko w bezpośrednim
`dependencies` projektu właściciela property.
