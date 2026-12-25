package pl.sca.fix.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.List;

/** Small diagnostic entry point for inspecting parser output without running the pipeline. */
public final class CliConfigurationPreview {
    private static final int HELP_OPTION_WIDTH = 52;

    private CliConfigurationPreview() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || contains(args, "--help") || contains(args, "-h")) {
            printHelp();
            return;
        }
        if (contains(args, "--version")) {
            System.out.println(CliVersion.displayName());
            return;
        }
        try {
            CliConfiguration configuration = new CliConfigurationParser().parse(args);
            ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
            System.out.println(mapper.writeValueAsString(configuration));
        } catch (CliConfigException exception) {
            System.err.println(exception.code() + " [" + exception.parameter() + "]: " + exception.getMessage());
            System.exit(2);
        }
    }

    private static boolean contains(String[] args, String expected) {
        for (String arg : args) if (expected.equals(arg)) return true;
        return false;
    }

    public static void printHelp() {
        System.out.println(CliVersion.displayName());
        System.out.println();
        System.out.println("Użycie:");
        System.out.println("  sca-fix-cli <komenda> [opcje]");
        System.out.println();
        System.out.println("Komendy:");
        commands(List.of(
                new String[]{"scan", "Analiza repozytorium, raportu i przygotowanie planu."},
                new String[]{"override-review", "Analiza override'ów Maven bez raportu podatności."},
                new String[]{"apply", "Zastosowanie planu w repozytorium."}));
        System.out.println();
        System.out.println("Opcje wspólne:");
        options(List.of(
                new String[]{"--config <plik.json>", "Dodatkowy plik konfiguracji."},
                new String[]{"--repository <ścieżka|url>", "Checkout lokalny albo adres repozytorium Git; domyślnie bieżący katalog (.)."},
                new String[]{"--projects <lista>", "Projekty groupId:artifactId albo '*', rozdzielone przecinkami."},
                new String[]{"--workspace-root <ścieżka>", "Katalog workspace'ów (domyślnie target/scafix/workspaces)."},
                new String[]{"--poms-root <ścieżka>", "Współdzielony cache POM-ów (domyślnie target/scafix/poms)."},
                new String[]{"--platform MAVEN|DOTNET", "Platforma analizy (domyślnie MAVEN)."},
                new String[]{"--ignore-local-changes", "Zezwala na pracę z lokalnymi zmianami; blokuje push."},
                new String[]{"--result SUCCESS|UPGRADE", "Sposób mapowania wyniku na kod procesu (domyślnie SUCCESS)."},
                new String[]{"--verbose", "Włącza szczegółowe komunikaty."},
                new String[]{"--proxy-host <host>", "Host proxy HTTP dla repozytoriów Maven."},
                new String[]{"--proxy-port <port>", "Port proxy HTTP (wymagany razem z hostem)."},
                new String[]{"--proxy-username <user>", "Opcjonalny użytkownik proxy."},
                new String[]{"--proxy-password <pass>", "Opcjonalne hasło proxy."},
                new String[]{"--help, -h", "Wyświetla pomoc."},
                new String[]{"--version", "Wyświetla wersję programu."}));
        System.out.println();
        System.out.println("scan:");
        options(List.of(
                new String[]{"--report-source file|owasp", "Źródło raportu; opcjonalne z --update-all."},
                new String[]{"--update-all", "Planuje aktualizacje bezpośrednich zależności, zewnętrznych parentów i BOM-ów; może działać bez raportu."},
                new String[]{"--nvd-api-key <key>", "Klucz NVD; alternatywnie zmienna NVD_API_KEY."},
                new String[]{"--dependency-check-version <version>", "Wersja pluginu OWASP Dependency-Check (domyślnie 12.1.9)."},
                new String[]{"--report-input <plik>", "Wejściowy raport dla source=file."},
                new String[]{"--report-output <plik>", "Opcjonalny zapis raportu kanonicznego."},
                new String[]{"--update-level MAJOR|MINOR|PATCH", "Poziom aktualizacji zależności."},
                new String[]{"--cve-override-update-level MAJOR|MINOR|PATCH", "Poziom tylko dla CVE_OVERRIDE; domyślnie PATCH."},
                new String[]{"--custom-update-level <lista>", "Poziom per biblioteka, np. org.springframework.boot:*:PATCH."},
                new String[]{"--cve-override-custom-update-level <lista>", "Poziom per biblioteka dla CVE_OVERRIDE."},
                new String[]{"--version-pattern <lista>", "Filtr zgodności pełnej wersji biblioteki."},
                new String[]{"--cve-override-version-pattern <lista>", "Filtr zgodności pełnej wersji dla CVE_OVERRIDE."},
                new String[]{"--managed-external-projects <lista>", "Zarządzane zewnętrzne projekty groupId:artifactId; wildcardy, lista po przecinku."},
                new String[]{"--skip-projects <lista>", "Wyklucza projekty groupId:artifactId po zastosowaniu zakresu."},
                new String[]{"--folders <lista>", "Dodaje projekty z folderów repozytorium rekurencyjnie."},
                new String[]{"--skip-folders <lista>", "Wyklucza projekty znajdujące się w folderach i podfolderach."},
                new String[]{"--parent-property-override-strategy PROJECT|DEEPEST_PARENT", "Miejsce tworzenia override property parenta; domyślnie DEEPEST_PARENT."},
                new String[]{"--ambiguous-strategy ALL|SKIP|COMMON_SOURCE", "Strategia obsługi niejednoznacznych wystąpień; domyślnie ALL."},
                new String[]{"--version-info-ttl <R1d,S10m>", "TTL cache wersji release/snapshot."},
                new String[]{"--validate-change ALWAYS|NEVER", "Walidacja techniczna każdej zmiany; domyślnie NEVER."},
                new String[]{"--threads <liczba>", "Rownolegla analiza projektow Maven (domyslnie 1)."},
                new String[]{"--commit-message-pattern <wzorzec>", "Wzorzec komunikatu Git commit z obsĹ‚ugÄ… znacznikĂłw planu i wykonania."},
                new String[]{"--override-review", "Dodaje etap OverrideReview do pełnego scan."},
                new String[]{"--apply", "Po planowaniu automatycznie stosuje plan; scan obsługuje też --commit i --push."},
                new String[]{"--disable-strategy <lista>", "Wyłącza strategie podczas apply, np. CVE_OVERRIDE,DIRECT_DEPENDENCY."},
                new String[]{"--skip-libraries <lista>", "Pomija biblioteki podczas apply, np. com.google.guava,org.apache:commons4,org.wso2:test-unit:3.*"},
                new String[]{"--continue <workspace-id>", "Wznawia workspace z config.json."},
                new String[]{"--restart <workspace-id>", "Tworzy nowy workspace na podstawie istniejącego."}));
        System.out.println();
        System.out.println("override-review:");
        System.out.println("  Uruchamia discovery, analizę Maven i OverrideReview bez raportu.");
        System.out.println("  Nie przyjmuje --report-source ani --report-input.");
        System.out.println("  --result UPGRADE zwraca 1, jeśli plan zawiera aktualizacje do zastosowania.");
        System.out.println();
        System.out.println("apply:");
        options(List.of(
                new String[]{"--plan <plik.json>", "Zastosowanie wskazanego planu."},
                new String[]{"--workspace <workspace-id>", "Zastosowanie planu z workspace."},
                new String[]{"--commit", "Wykonuje commit zmian."},
                new String[]{"--branch <nazwa>", "Opcjonalny branch docelowy."},
                new String[]{"--push <no-force|force|force-with-lease>", "Commit i push w wybranym trybie; włącza apply."},
                new String[]{"(wymagane)", "Dokładnie jedno z --plan albo --workspace."},
                new String[]{"(ograniczenie)", "--push nie działa z --ignore-local-changes i wymaga --commit."}));
        System.out.println();
        System.out.println("Priorytet konfiguracji:");
        System.out.println("  wartości domyślne < config.json workspace < --config < parametry CLI");
        System.out.println("  settings.xml < workspace config.json < --config < parametry CLI (proxy).");
        System.out.println("  Parametry listowe są scalane i deduplikowane; --projects zastępuje domyślne *.");
        System.out.println("  Sekrety nie są prezentowane w logu.");
        System.out.println();
        System.out.println("Przykłady:");
        System.out.println("  sca-fix-cli scan --repository ./checkout --report-source file --report-input scan.json");
        System.out.println("  sca-fix-cli scan --continue 20261122-120000");
        System.out.println("  sca-fix-cli scan --restart 20261122-120000 --config config.json");
        System.out.println("  sca-fix-cli override-review --repository ./checkout");
        System.out.println("  sca-fix-cli scan --repository ./checkout --report-source file --report-input scan.json --result UPGRADE");
        System.out.println("  sca-fix-cli scan --repository ./checkout --update-all --result UPGRADE");
        System.out.println("  sca-fix-cli override-review --repository ./checkout --result UPGRADE");
        System.out.println("  sca-fix-cli apply --workspace 20261122-120000 --commit");
        System.out.println("  sca-fix-cli apply --plan ./plan.json --repository ./checkout");
    }

    private static void commands(List<String[]> values) {
        for (String[] value : values) System.out.printf("  %-18s%s%n", value[0], value[1]);
    }

    private static void options(List<String[]> values) {
        for (String[] value : values) System.out.printf("  %-" + HELP_OPTION_WIDTH + "s%s%n", value[0], value[1]);
    }

    private static void printLegacyHelp() {
        System.out.println(CliVersion.displayName());
        System.out.println();
        System.out.println("Użycie:");
        System.out.println("  sca-fix-cli <komenda> [opcje]");
        System.out.println();
        System.out.println("Komendy:");
        System.out.println("  scan             Analiza repozytorium, raportu i przygotowanie planu.");
        System.out.println("  override-review  Analiza override'ów Maven bez raportu podatności.");
        System.out.println("  apply            Zastosowanie planu w repozytorium.");
        System.out.println();
        System.out.println("Opcje wspólne:");
        System.out.println("  --config <plik.json>       Dodatkowy plik konfiguracji.");
        System.out.println("  --repository <ścieżka|url>  Checkout lokalny albo adres repozytorium Git; domyślnie bieżący katalog (.).");
        System.out.println("  --projects <lista>         Projekty groupId:artifactId albo '*', rozdzielone przecinkami.");
        System.out.println("  --workspace-root <ścieżka> Katalog workspace'ów (domyślnie target/scafix/workspaces).");
        System.out.println("  --poms-root <ścieżka>      Współdzielony cache POM-ów (domyślnie target/scafix/poms).");
        System.out.println("  --platform MAVEN|DOTNET    Platforma analizy (domyślnie MAVEN).");
        System.out.println("  --ignore-local-changes     Zezwala na pracę z lokalnymi zmianami; blokuje push.");
        System.out.println("  --result SUCCESS|UPGRADE  Sposób mapowania wyniku na kod procesu (domyślnie SUCCESS).");
        System.out.println("  --verbose                  Włącza szczegółowe komunikaty.");
        System.out.println("  --proxy-host <host>        Host proxy HTTP dla repozytoriów Maven.");
        System.out.println("  --proxy-port <port>        Port proxy HTTP (wymagany razem z hostem).");
        System.out.println("  --proxy-username <user>    Opcjonalny użytkownik proxy.");
        System.out.println("  --proxy-password <pass>    Opcjonalne hasło proxy.");
        System.out.println("  --help, -h                 Wyświetla pomoc.");
        System.out.println("  --version                  Wyświetla wersję programu.");
        System.out.println();
        System.out.println("scan:");
        System.out.println("  --report-source file|owasp     Źródło raportu; opcjonalne z --update-all.");
        System.out.println("  --update-all                   Planuje aktualizacje zależności, zewnętrznych parentów i BOM-ów; może działać bez raportu.");
        System.out.println("  --nvd-api-key <key>            Klucz NVD; alternatywnie zmienna NVD_API_KEY.");
        System.out.println("  --report-input <plik>          Wejściowy raport dla source=file.");
        System.out.println("  --report-output <plik>         Opcjonalny zapis raportu kanonicznego.");
        System.out.println("  --update-level MAJOR|MINOR|PATCH");
        System.out.println("  --cve-override-update-level MAJOR|MINOR|PATCH  Poziom tylko dla strategii CVE_OVERRIDE; domyslnie PATCH.");
        System.out.println("  --custom-update-level <lista>   Poziom per biblioteka, np. org.springframework.boot:*:PATCH.");
        System.out.println("  --cve-override-custom-update-level <lista>   Poziom per biblioteka dla CVE_OVERRIDE.");
        System.out.println("  --version-pattern <lista>   Filtr zgodności pełnej wersji biblioteki.");
        System.out.println("  --cve-override-version-pattern <lista>   Filtr zgodności pełnej wersji dla CVE_OVERRIDE.");
        System.out.println("  --managed-external-projects <lista>   Zewnętrzne projekty groupId:artifactId, lista po przecinku.");
        System.out.println("  --skip-projects <lista>         Wyklucza projekty groupId:artifactId po zastosowaniu zakresu.");
        System.out.println("  --folders <lista>               Dodaje projekty z folderów repozytorium rekurencyjnie.");
        System.out.println("  --skip-folders <lista>          Wyklucza projekty z folderów i podfolderów.");
        System.out.println("  --parent-property-override-strategy PROJECT|DEEPEST_PARENT (domyślnie DEEPEST_PARENT)");
        System.out.println("  --ambiguous-strategy ALL|SKIP|COMMON_SOURCE (domyślnie ALL)");
        System.out.println("  --version-info-ttl <R1d,S10m>  TTL cache wersji release/snapshot.");
        System.out.println("  --validate-change ALWAYS|NEVER  Walidacja techniczna każdej zmiany; domyślnie NEVER.");
        System.out.println("  --threads <liczba>              Rownolegla analiza projektow Maven (domyslnie 1).");
        System.out.println("  --commit-message-pattern <wzorzec>  Wzorzec komunikatu Git commit z obsĹ‚ugÄ… znacznikĂłw planu i wykonania.");
        System.out.println("  --override-review              Dodaje etap OverrideReview do pełnego scan.");
        System.out.println("  --apply                        Po planowaniu automatycznie stosuje plan; scan obsługuje też --commit i --push.");
        System.out.println("  --disable-strategy <lista>    Wyłącza strategie podczas apply, np. CVE_OVERRIDE,DIRECT_DEPENDENCY.");
        System.out.println("  --skip-libraries <lista>      Pomija biblioteki podczas apply, np. com.google.guava,org.apache:commons4,org.wso2:test-unit:3.*");
        System.out.println("  --continue <workspace-id>      Wznawia workspace z config.json.");
        System.out.println("  --restart <workspace-id>       Tworzy nowy workspace na podstawie istniejącego.");
        System.out.println();
        System.out.println("override-review:");
        System.out.println("  Uruchamia discovery, analizę Maven i OverrideReview bez raportu.");
        System.out.println("  Nie przyjmuje --report-source ani --report-input.");
        System.out.println();
        System.out.println("apply:");
        System.out.println("  --plan <plik.json>             Zastosowanie wskazanego planu.");
        System.out.println("  --workspace <workspace-id>     Zastosowanie planu z workspace.");
        System.out.println("  --commit                       Wykonuje commit zmian.");
        System.out.println("  --branch <nazwa>               Opcjonalny branch docelowy.");
        System.out.println("  --push <no-force|force|force-with-lease>  Commit i push w wybranym trybie.");
        System.out.println("  Wymagane jest dokładnie jedno z --plan albo --workspace.");
        System.out.println("  --push nie działa z --ignore-local-changes i wymaga --commit.");
        System.out.println();
        System.out.println("Priorytet konfiguracji:");
        System.out.println("  wartości domyślne < config.json workspace < --config < parametry CLI");
        System.out.println("  settings.xml < workspace config.json < --config < parametry CLI (proxy).");
        System.out.println("  Parametry listowe są scalane i deduplikowane; --projects zastępuje domyślne *.");
        System.out.println("  Sekrety nie są prezentowane w logu.");
        System.out.println();
        System.out.println("Przykłady:");
        System.out.println("  sca-fix-cli scan --repository ./checkout --report-source file --report-input scan.json");
        System.out.println("  sca-fix-cli scan --continue 20261122-120000");
        System.out.println("  sca-fix-cli scan --restart 20261122-120000 --config config.json");
        System.out.println("  sca-fix-cli override-review --repository ./checkout");
        System.out.println("  sca-fix-cli apply --workspace 20261122-120000 --commit");
        System.out.println("  sca-fix-cli apply --plan ./plan.json --repository ./checkout");
    }
}
