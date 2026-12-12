# PATTERN1 — reguła wzorca wersji

Przypadek sprawdza działanie `versionPatterns` jako filtra kandydatów po zwykłym poziomie `MINOR`
dla wskazanej biblioteki. Kandydat `1.3.0-springboot-4.2.0` jest akceptowany,
ponieważ grupa przechwytująca `4` jest taka sama jak w wersji bieżącej.
Kandydat z linią `springboot-5` jest odrzucany przez regułę wzorca.
