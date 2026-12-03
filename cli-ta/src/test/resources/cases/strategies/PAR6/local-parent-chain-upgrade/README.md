# PAR6/local-parent-chain-upgrade

Podatna biblioteka jest zarządzana przez zewnętrzny łańcuch parentów:

`app* → local-parent-par6* → platform-parent-par6 → company-parent-par6`

Raport wskazuje bibliotekę zarządzaną przez `company-parent-par6`. Planner powinien
przejść przez wspólne drzewo parentów i utworzyć `UPGRADE_PARENT` dla ostatniego
parenta należącego do repozytorium, czyli `local-parent-par6`, aktualizując jego
bezpośredni parent `platform-parent-par6`.
