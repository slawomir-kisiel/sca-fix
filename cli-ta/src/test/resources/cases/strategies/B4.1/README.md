# B4.1 — Property używane przez dependency, zgodne użycie w parent

`app/pom.xml` deklaruje lokalne `a.version=1.0.0` i używa go pośrednio przez
dependency zarządzane w parent POM. Parent dostarcza `a.version=1.1.0` oraz
zarządza tym samym artefaktem z użyciem tej property.

Raport SCA jest pusty. Przypadek sprawdza, że zgodne użycie property w parent
kwalifikuje usunięcie lokalnego override i nie tworzy usunięcia lokalnego
dependencyManagement, którego app nie deklaruje.
