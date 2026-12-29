# BOM2 — property importu zewnętrznego BOM-u

Zewnętrzny parent definiuje property `platform.version` i używa go do importu
zewnętrznego BOM-u. BOM zarządza wersją podatnej biblioteki. Plan powinien
nadpisać property w lokalnym projekcie granicznym przez
`PARENT_PROPERTY_OVERRIDE`, zamiast tworzyć `CVE_OVERRIDE`.
