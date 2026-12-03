# EXT1 — zarządzany zewnętrzny parent

Fixture weryfikuje obsługę parametru `managedExternalProjects`.

Podatna biblioteka jest zarządzana przez zewnętrzny parent `scafixfixture.external:parent-parent-ext1`. Parent ma nowszą wersję, ale jest oznaczony jako zarządzany w innym repozytorium. Plan powinien utworzyć informacyjny element `UPGRADE_EXT_PARENT`, bez docelowej wersji i bez modyfikowania lokalnego POM-u.
