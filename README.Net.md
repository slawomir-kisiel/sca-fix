# sca-fix — pipeline dla projektów .NET

## 1. Cel i zakres

Pipeline platformy DOTNET służy do:

1. znalezienia śledzonych projektów .NET w checkoutcie Git;
2. odczytania rzeczywistego grafu pakietów NuGet z pliku obj/project.assets.json;
3. wczytania albo wygenerowania raportu OWASP Dependency-Check;
4. powiązania podatnych pakietów z projektami i frameworkami docelowymi;
5. znalezienia nowszych wersji w rejestrze NuGet;
6. przygotowania PlanItem wskazujących dokładne miejsce zmiany;
7. opcjonalnego zastosowania planu w plikach .csproj, Directory.Packages.props lub plikach właściwości MSBuild.

Implementacja .NET jest równoległa do Maven. Wspólny pozostaje model workspace, raportu kanonicznego, korelacji, planu i wyników apply, natomiast discovery, analiza zależności, wybór wersji i edycja źródeł są realizowane przez komponenty .NET/NuGet.

Aktualnie obsługiwane są pakiety NuGet identyfikowane przez PURL pkg:nuget/.... Raporty dotyczące JavaScript/npm, samych CPE albo pakietów tranzytywnych bez jednoznacznego miejsca edycji nie są automatycznie planowane.

## 2. Wymagania środowiskowe

Potrzebne są:

- Java zgodna z wersją wymaganą przez CLI;
- Git dostępny w PATH;
- lokalny checkout repozytorium .NET;
- SDK .NET, aby wykonać restore i wygenerować pliki assets;
- dostęp do rejestru NuGet podczas wyszukiwania wersji;
- dostęp do OWASP/NVD, jeżeli raport ma być generowany przez --report-source owasp;
- klucz NVD zalecany przy generowaniu raportu OWASP, przekazany przez --nvd-api-key albo NVD_API_KEY.

Parametr --repository powinien wskazywać katalog zawierający checkout Git. Przed skanowaniem należy mieć dostępne pliki projektu oraz, dla każdego analizowanego projektu, aktualny obj/project.assets.json.

## 3. Uruchomienie

### 3.1. Istniejący raport OWASP

~~~
java -jar cli\target\sca-fix-cli-0.4.4-all.jar scan `
  --platform DOTNET `
  --repository C:\workspace\dotnet\eShop `
  --report-source file `
  --report-input C:\workspace\dotnet\nvd\dependency-check-report.json `
  --update-level MINOR `
  --result UPGRADE `
  --verbose
~~~

--report-source file tylko wczytuje plik wskazany przez --report-input; nie wykonuje skanowania.

### 3.2. Automatyczne wygenerowanie raportu OWASP

~~~
$env:NVD_API_KEY = "TU_WKLEJ_KLUCZ"
java -jar cli\target\sca-fix-cli-0.4.4-all.jar scan `
  --platform DOTNET `
  --repository C:\workspace\dotnet\eShop `
  --report-source owasp `
  --update-level MINOR `
  --result UPGRADE `
  --verbose
~~~

Dla platformy .NET CLI uruchamia lokalne polecenie dependency-check, a nie plugin Maven. Koncepcyjnie wykonywane są argumenty:

~~~
dependency-check
  --project <nazwa-katalogu-repozytorium>
  --scan <checkout>
  --format JSON
  --format HTML
  --prettyPrint
  --out <workspace>/reports/owasp
  [--nvdApiKey <klucz>]
  --exclude **/bin/**
  --exclude **/obj/**
  --exclude **/artifacts/**
  --exclude **/.git/**
~~~

CLI oczekuje pliku JSON pod <workspace>/reports/owasp/dependency-check-report.json. HTML pozostaje artefaktem do ręcznej inspekcji.

### 3.3. Zastosowanie planu

~~~
java -jar cli\target\sca-fix-cli-0.4.4-all.jar apply `
  --workspace <workspace-id> `
  --repository C:\workspace\dotnet\eShop
~~~

Albo z pliku planu:

~~~
java -jar cli\target\sca-fix-cli-0.4.4-all.jar apply `
  --plan .\plan.json `
  --repository C:\workspace\dotnet\eShop
~~~

Wariant scan --apply stosuje plan automatycznie po planowaniu. Obowiązują wtedy również opcje apply, w szczególności kontrola lokalnych zmian, --commit i --push, jeśli są dostępne dla danego uruchomienia.

## 4. Kolejność etapów

~~~
DISCOVERY
    ↓
MAVEN_ANALYSIS  (dla DOTNET: analiza projektów i grafów NuGet)
    ↓
REPORT
    ↓
CORRELATION
    ↓
PLANNING
    ↓
APPLY           (tylko z --apply)
    ↓
SUMMARY
~~~

Nazwa MAVEN_ANALYSIS jest zachowana w wspólnym modelu pipeline'u dla kompatybilności. Dla --platform DOTNET nie jest wykonywane mvn dependency:tree ani effective-pom; etap analizuje pliki NuGet. APPLY jest warunkowy.

### 4.1. Discovery

Discovery uruchamia git ls-files -z, dlatego analizowane są wyłącznie pliki śledzone przez Git. Pliki nieśledzone, ignorowane przez .gitignore albo znajdujące się poza checkoutem nie są projektami wejściowymi.

Rozpoznawane są:

- *.csproj — aktualnie obsługiwany typ projektu;
- *.fsproj i *.vbproj — wykrywane, ale oznaczane jako typy nieobsługiwane przez aktualny parser planowania.

Zbierane są również wpływające pliki: global.json, NuGet.config, Directory.Packages.props, Directory.Build.props, Directory.Build.targets oraz pliki rozwiązania *.sln i *.slnx.

--projects ogranicza początkowy wybór. Dla .NET selektor odnosi się do ścieżki względnej albo nazwy pliku projektu i obsługuje wzorce glob, np. src/**/*.csproj. Po wyborze projektów discovery domyka graf ProjectReference, dodając śledzone projekty referencjonowane przez wybrane projekty.

Wynik zapisuje:

~~~
<workspace>/discovery.json
~~~

Nieobsługiwany typ projektu tworzy ostrzeżenie UNSUPPORTED_PROJECT_TYPE, ale nie musi zatrzymać pozostałych projektów.

### 4.2. Analiza zależności

Dla każdego projektu CLI szuka:

~~~
<katalog-projektu>/obj/project.assets.json
~~~

Plik jest wynikiem dotnet restore i źródłem rzeczywiście rozwiązanych pakietów oraz TFM. Parser odczytuje targets i libraries, tworząc graf zawierający pakiet, rozwiązaną wersję, framework docelowy, zależności bezpośrednie i tranzytywne, wystąpienia oraz indeks packageId -> occurrences.

Graf zapisuje się w:

~~~
<workspace>/projects/<bezpieczna-ścieżka-projektu>/dependency-graph.json
~~~

Brak project.assets.json nie daje wiarygodnego grafu dla projektu. Taki projekt nie dostarczy wystąpień do korelacji, więc nie powstaną PlanItems dla zależności, których nie da się potwierdzić. CLI nie wykonuje obecnie automatycznego restore przed analizą:

~~~
dotnet restore C:\workspace\dotnet\eShop
~~~

### 4.3. Import raportu

Raport kanoniczny zapisuje się w:

~~~
<workspace>/report.json
~~~

Dla DOTNET adapter używa wskazówki dotnet również przy --report-source file. PURL:

~~~
pkg:nuget/Aspire.Hosting.PostgreSQL@17.0.0
~~~

jest mapowany na groupId=nuget, artifactId=Aspire.Hosting.PostgreSQL, version=17.0.0.

Rekordy pkg:javascript, same CPE i inne nieobsługiwane typy mogą pozostać w raporcie źródłowym, lecz są pomijane przez planer .NET i zgłaszane jako ostrzeżenia.

### 4.4. Korelacja

Korelator porównuje podatne biblioteki z raportu z indeksem grafów project.assets.json. Dopasowanie wymaga:

1. groupId=nuget;
2. zgodnego identyfikatora pakietu;
3. zgodnej wersji rozwiązanej;
4. projektu i frameworka w odkrytym zakresie.

Korelacja zachowuje wszystkie potwierdzone konteksty, ponieważ pakiet może występować w wielu projektach albo dla wielu TFM. Wynik zapisuje się w:

~~~
<workspace>/correlations.json
~~~

### 4.5. Planowanie

Dla każdej podatnej biblioteki NuGet planer:

1. pobiera wersje z NuGet V3;
2. odrzuca wersje niepoprawne, nie-nowsze i niespełniające --update-level;
3. wybiera najwyższą zgodną wersję;
4. wyszukuje jednoznaczne źródło wersji;
5. tworzy PlanItem, jeśli źródło można bezpiecznie zmienić.

Obsługiwane poziomy:

- PATCH — tylko patch;
- MINOR — patch lub minor w tym samym major;
- MAJOR — także zmiana major.

| Strategia | Miejsce wersji |
|---|---|
| DIRECT_PACKAGE | wersja w PackageReference w .csproj — atrybut Version albo element Version |
| CENTRAL_PACKAGE | PackageVersion w Directory.Packages.props |
| MSBUILD_PROPERTY | właściwość MSBuild w pliku props/targets lub innym wpływającym pliku |

Pakiet tranzytywny bez jednoznacznej deklaracji jest pomijany z ostrzeżeniem UNSUPPORTED_TRANSITIVE; CLI nie dodaje arbitralnie nowego PackageReference.

Plan zapisuje się w:

~~~
<workspace>/plan.json
~~~

Zawiera m.in. projekt, artefakt nuget:<packageId>, wersję bieżącą i docelową, strategię, finding, hash źródła, bazowy commit oraz szczegóły tfm, sourceFile, sourceElement, propertyName.

### 4.6. Apply

Dla każdego PlanItem CLI odczytuje sourceFile, sprawdza zapisany hash, lokalizuje dokładnie jedno wskazane miejsce XML, zamienia starą wersję na docelową i zapisuje status APPLIED, FAILED albo SKIPPED.

Edytor obsługuje atrybutową i elementową wersję PackageReference, centralny PackageVersion oraz właściwość MSBuild. Przy niezgodnym hashu albo niejednoznacznej lokalizacji nie zgaduje innego miejsca. Pozostałe pozycje są nadal przetwarzane.

Wyniki zapisują się w:

~~~
<workspace>/plan.json
<workspace>/apply-summary.json
~~~

Obecna ścieżka CLI dla .NET nie uruchamia automatycznie po edycji dotnet restore, dotnet build ani dotnet test. Należy wykonać je jawnie:

~~~
dotnet restore C:\workspace\dotnet\eShop
dotnet build C:\workspace\dotnet\eShop
dotnet test C:\workspace\dotnet\eShop
~~~

## 5. Struktura workspace

~~~
target/scafix/workspaces/<workspace-id>/
├── config.json
├── discovery.json
├── report.json
├── correlations.json
├── plan.json
├── apply-summary.json                 # po apply
├── reports/
│   └── owasp/                         # przy report-source=owasp
│       ├── dependency-check-report.json
│       └── dependency-check-report.html
└── projects/
    ├── src__ProjectA__ProjectA.csproj/
    │   └── dependency-graph.json
    └── src__ProjectB__ProjectB.csproj/
        └── dependency-graph.json
~~~

config.json przechowuje konfigurację niezbędną do kontynuacji workspace. Sekretów nie należy zapisywać w pliku; klucz NVD można dostarczyć przez zmienną środowiskową. Cache POM-ów i cache wersji Maven nie są wymagane dla DOTNET.

## 6. Konfiguracja i kontynuacja

Najczęściej używane parametry:

~~~
--platform DOTNET
--repository <checkout>
--projects <glob,...>
--report-source file|owasp
--report-input <plik>
--nvd-api-key <klucz>
--update-level MAJOR|MINOR|PATCH
--result SUCCESS|UPGRADE
--ignore-local-changes
--verbose
--apply
~~~

Przy --continue <workspace-id> CLI odczytuje konfigurację workspace. Jawne parametry CLI mają wyższy priorytet. Zmiana raportu, zakresu projektów albo poziomu aktualizacji powinna powodować ponowne wykonanie zależnych etapów.

--ignore-local-changes pozwala rozpocząć pracę z lokalnymi zmianami. Kontrola hashy i lokalizacji nadal chroni przed zapisaniem planu w innym miejscu.

## 7. Wynik i kody wyjścia

Na końcu CLI renderuje tabelę planu, ostrzeżenia i błędy. Należy rozróżnić:

- status SUCCESS — pipeline zakończył się poprawnie;
- status FAILED — błąd etapu albo nieudane zastosowanie;
- kod 1 przy --result UPGRADE — poprawne skanowanie z możliwymi aktualizacjami;
- dane z plan.json i apply-summary.json — szczegółowy wynik niezależny od kodu procesu.

Brak PlanItems może oznaczać brak pakietów NuGet, brak wersji w assets, brak nowszej wersji w dozwolonym poziomie, brak edytowalnego źródła, zbyt wąski --projects albo rekord innej technologii.

## 8. Najczęstsze problemy

### Raport jest, ale plan jest pusty

Sprawdź: --platform DOTNET, PURL pkg:nuget, istniejący project.assets.json, zgodną wersję, nowszego kandydata, deklarację wersji oraz zakres --projects.

### Brak project.assets.json

Wykonaj dotnet restore w checkoutcie i ponów skan. Dla prywatnego feedu skonfiguruj NuGet.config i credential provider przed uruchomieniem CLI.

### Brak źródła wersji

Raport i assets opisują graf rozwiązany, ale plan wymaga edytowalnej deklaracji. Dla pakietu tranzytywnego trzeba zmienić bezpośredni projekt albo centralne zarządzanie pakietami, jeżeli repozytorium na to pozwala.

### OWASP nie kończy się albo raport jest pusty

Sprawdź dostępność dependency-check, sieć, katalog wyjściowy i klucz NVD. Wygeneruj raport osobno i użyj --report-source file, aby oddzielić problem OWASP od importu i planowania.

### Apply nie może zmienić pliku

Sprawdź apply-summary.json, status PlanItem i errorMessage. Typowe przyczyny to zmiana pliku po przygotowaniu planu albo niejednoznaczna lokalizacja XML.

## 9. Ograniczenia

- Automatycznie planowane są pakiety NuGet; inne ekosystemy z raportu są pomijane.
- *.fsproj i *.vbproj są rozpoznawane, ale aktualny parser planowania obsługuje przede wszystkim .csproj.
- Analiza opiera się na istniejącym project.assets.json; pipeline nie wykonuje automatycznego restore przed analizą.
- Domyślne wyszukiwanie wersji korzysta z publicznego NuGet V3.
- Prywatne feedy i credentiale są konfigurowane dla SDK/NuGet; CLI ich nie zapisuje.
- Tranzytywne pakiety bez jednoznacznej deklaracji nie są automatycznie dodawane.
- override-review, effective POM, dependency tree i cache POM-ów dotyczą Maven.
- Po apply weryfikacja restore/build/test pozostaje krokiem użytkownika.

## 10. Zalecany pełny przebieg

~~~
# 1. Przygotowanie grafów NuGet
dotnet restore C:\workspace\dotnet\eShop

# 2. Skan i przygotowanie planu
java -jar cli\target\sca-fix-cli-0.4.4-all.jar scan `
  --platform DOTNET `
  --repository C:\workspace\dotnet\eShop `
  --report-source owasp `
  --update-level MINOR `
  --result UPGRADE `
  --verbose

# 3. Ręczna weryfikacja plan.json i zastosowanie
java -jar cli\target\sca-fix-cli-0.4.4-all.jar apply `
  --workspace <workspace-id> `
  --repository C:\workspace\dotnet\eShop

# 4. Weryfikacja zmian
dotnet restore C:\workspace\dotnet\eShop
dotnet build C:\workspace\dotnet\eShop
dotnet test C:\workspace\dotnet\eShop

# 5. Inspekcja zmian Git
git -C C:\workspace\dotnet\eShop diff
git -C C:\workspace\dotnet\eShop status --short
~~~

Takie rozdzielenie pozwala niezależnie zweryfikować raport, plan, zmianę źródeł i wynik kompilacji, a także ponowić tylko etap wymagający poprawy.
