# B4.2 — Property używane przez dependency i dependencyManagement

App używa lokalnego `a.version` zarówno w dependency, jak i w lokalnym
dependencyManagement. Parent dostarcza nowszą wartość i zarządza tym samym
artefaktem. Oczekiwane są `REMOVE_PROPERTY` oraz `REMOVE_DEPENDENCY_MANAGEMENT`.
