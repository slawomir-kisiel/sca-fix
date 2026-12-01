# PAR5/parent-chain-upgrade — przypadek planowania

Podatna biblioteka jest zarządzana przez drugi poziom łańcucha parentów:

`app → starter-parent-par5 → dependencies-parent-par5 → vulnerable-library`

Raport wskazuje `vulnerable-library:1.2.0`, ale zmiana powinna dotyczyć bezpośredniego parenta aplikacji,
czyli `starter-parent-par5`. Oczekiwany jest jeden element planu `UPGRADE_PARENT` dla zmiany `1.0.0 → 1.1.0`.
