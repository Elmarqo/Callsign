# CLAUDE.md — Callsign

> Aplikacja nazywa się „Callsign”. Ten plik opisuje cel projektu, decyzje i zasady pracy. Czytaj go na początku każdej sesji.

## Cel

Desktopowa aplikacja dla pilota wirtualnego (VATSIM, MSFS), która szybko odpowiada na pytanie:
**„Jakie realne loty wylatują z lotniska X samolotem typu Y — dokąd i pod jakim numerem/callsignem?”**

Wynik służy do planowania realistycznych lotów w symulatorze (callsign do flight planu, trasa, typ samolotu).

### Scenariusz użycia

1. Użytkownik wpisuje **ICAO lotniska wylotowego** (np. `KPHX`).
2. Wybiera / wpisuje **typ samolotu** (np. `A321`, `A320 family`, `A350`, `A220`).
3. Wybiera **okres** (domyślnie ostatnie 7 dni; max 7 dni na jedno zapytanie).
4. Dostaje tabelę zgrupowanych rejsów.

### Kolumny wyniku

| Kolumna | Przykład | Uwagi |
|---|---|---|
| Callsign | `AAL1234` | z danych; to wpisuje się w flight plan VATSIM |
| Nr lotu | `AA1234` | wyliczany z callsignu (ICAO linii → IATA) |
| Linia | American Airlines | z prefiksu callsignu |
| Przylot | `KORD` (+ nazwa, jeśli dostępna) | destynacja szacowana przez źródło danych; może być pusta; w UI „Przylot” (dawniej „Destynacja”, zmiana 2026-12-18) |
| Typ dokładny | `A21N` | kod ICAO typu |
| Czas lotu | `3:05` | mediana `lastSeen − firstSeen` lotów z wiersza (OpenSky); zastąpił kolumnę „Widziany” (decyzja 2026-12-12) |
| Ostatnio | `2026-12-11` | data ostatniego lotu |
| Rejestracja | `N400ZZ` | opcjonalnie, ostatnia widziana |

Grupowanie: ten sam callsign + ta sama destynacja + ten sam typ = jeden wiersz (decyzja użytkownika 2026-12-12: jeden typ = jeden wiersz, ten sam callsign może wystąpić w kilku wierszach, np. A320 i A20N).
Loty bez rozpoznanej linii (callsign spoza `airlines.csv`, np. prywatne) **nie są wyświetlane** (decyzja 2026-12-12).
Loty bez destynacji (`estArrivalAirport` = null) **nie są wyświetlane** (decyzja użytkownika 2026-12-12), tak jak loty bez rozpoznanego typu. Liczba pominiętych nie jest nigdzie pokazywana — nad tabelą tylko stała podpowiedź „Pomijane są loty bez typu, destynacji lub linii oraz spoza listy typów” (stan 2026-12-14).
Destynacja równa lotnisku wylotu (OpenSky skleja lot tam i z powrotem, gdy nie zauważy lądowania; np. KSEA → KSEA, ~13 h) liczy się jako brak destynacji i też nie jest wyświetlana (decyzja użytkownika 2026-12-14; `OpenSkySource.parseDepartures`).
Destynacja spoza `airports.csv` (małe lądowisko najbliższe miejscu, gdzie OpenSky zgubił samolot, np. `KR-0299` zamiast RKSI, `RU-10179` zamiast UUDD) też liczy się jako brak destynacji (decyzja użytkownika 2026-12-15).
Sortowanie domyślne: po liczbie wystąpień malejąco (licznik nie jest już pokazywany).

## Stack i środowisko

- **Java 21** (Temurin 21 na Macu M1 / arm64, Red Hat OpenJDK 21 na Windows). Nie podnosić wersji JDK.
- **Maven**, **JavaFX 21** (`org.openjfx`, `javafx-maven-plugin`) — musi działać na macOS arm64 i Windows x64.
- **VS Code** na dwóch komputerach, synchronizacja przez **GitHub**.
- HTTP: `java.net.http.HttpClient` (bez dodatkowych bibliotek HTTP).
- JSON: Jackson (`jackson-databind`).
- CSV (baza samolotów): Apache Commons CSV albo ręczny parser — bez ciężkich zależności.
- Testy: JUnit 5.

Uruchamianie: `mvn javafx:run`. Build musi przechodzić `mvn clean verify` na obu systemach.

## Architektura

```
ui/            JavaFX: formularz (lotnisko, typ, okres), tabela wyników, pasek statusu
core/          logika: filtr typów, grupowanie, mapowanie callsign → nr lotu
source/        interfejs FlightDataSource + implementacje
  OpenSkySource      (domyślne, darmowe)
  Fr24Source         (opcjonalne, płatne — dopiero później)
data/          AircraftDatabase (icao24 → typ, rejestracja), AirlineDirectory (ICAO ↔ IATA, nazwa)
cache/         lokalny cache odpowiedzi API i bazy samolotów
config/        ładowanie ustawień i sekretów
```

**Kluczowa zasada:** źródło danych jest wymienne. Cała aplikacja zna tylko `FlightDataSource`:

```java
public interface FlightDataSource {
    List<FlightRecord> departures(String airportIcao, Instant from, Instant to, TypeFilter types);
    String name();
}
```

`FlightRecord` jest wspólnym modelem (callsign, icao24, typ, rejestracja, origin, destination, czas odlotu). Każde źródło mapuje swoje dane do tego modelu.

## Źródło 1: OpenSky Network (domyślne, darmowe)

- Użytek niekomercyjny, darmowe konto. Zalogowany użytkownik ma **4000 kredytów API dziennie**.
- **Autoryzacja: OAuth2 client credentials** (client ID + secret wygenerowane na koncie OpenSky):
  `POST https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token`
  z `grant_type=client_credentials`, `client_id`, `client_secret` → `access_token`, potem nagłówek `Authorization: Bearer <token>`. Token cache'ować do wygaśnięcia.
- **Odloty:** `GET https://opensky-network.org/api/flights/departure?airport=KPHX&begin=<unix>&end=<unix>`
  - okno `end - begin` maks. **7 dni** (niepewne, zob. „Ustalenia”),
  - pola odpowiedzi m.in.: `icao24`, `callsign` (z białymi znakami — trimować), `firstSeen`, `lastSeen`, `estDepartureAirport`, `estArrivalAirport` (może być `null`),
  - 404 = brak lotów w oknie (to nie błąd),
  - 429 = wyczerpane kredyty → pokazać komunikat z nagłówka `X-Rate-Limit-Retry-After-Seconds`.
- **Typu samolotu NIE ma w odpowiedzi.** Dopasowanie po `icao24` z publicznej bazy samolotów OpenSky (CSV, pobierana raz i trzymana lokalnie, odświeżana ręcznie z UI). Brak wpisu → lot **pomijany na liście** (decyzja użytkownika 2026-12-12, zamiast przełącznika „pokaż nieznane typy”); liczba pominiętych nie jest pokazywana (zob. „Grupowanie” wyżej).

### Do zweryfikowania przy implementacji (nie zgadywać)

- Aktualny URL i format pliku bazy samolotów OpenSky (nazwy kolumn: `icao24`, `typecode`, `registration`, `operatoricao` itd.).
- Czy dane `flights/departure` są dostępne na bieżąco, czy dopiero po nocnym przetwarzaniu (wtedy domyślne okno kończy się wczoraj).
- Aktualny koszt kredytowy endpointu `flights/departure`.

Sprawdź w oficjalnej dokumentacji: https://openskynetwork.github.io/opensky-api/rest.html

## Źródło 2: Flightradar24 API (opcjonalne, później)

- Płatne osobno (plan Explorer ~9 USD/mies., 30 000 kredytów). Abonament Silver/Gold **nie** daje dostępu do API.
- Nie implementować, dopóki użytkownik nie zdecyduje. Ale interfejs musi to umożliwiać.
- Przewidywany endpoint: `GET https://fr24api.flightradar24.com/api/flight-summary/light?airports=outbound:KPHX&aircraft=A321,A21N&flight_datetime_from=...&flight_datetime_to=...`, nagłówek `Authorization: Bearer <token>` (sprawdzić, czy wymagany jest też `Accept-Version`).
- Zwraca od razu typ, operatora, lotnisko docelowe → nie potrzebuje bazy samolotów.
- Jest darmowy sandbox do testów kodu.
- **Nigdy nie scrapować strony flightradar24.com** (łamie regulamin).

## Filtr typów (TypeFilter)

**Decyzja użytkownika 2026-12-12 (zastępuje rodziny poniżej):** typy wybiera się z listy z ptaszkami; lista jest w edytowalnym pliku `~/.callsign/aircraft-types.txt` (jedna linia: kod ICAO + opcjonalna nazwa, `#` = komentarz), tworzonym przy pierwszym uruchomieniu z `src/main/resources/callsign/data/aircraft-types.txt`. Edycja: lista typów → „Edytuj listę…” / „Wczytaj ponownie” albo Ustawienia → „Lista typów samolotów”. Nic nie zaznaczone = wszystkie typy z pliku; typy spoza pliku nigdy nie są pokazywane (liczone jako pominięte).

Pierwotny plan (nieużywany): użytkownik wpisuje nazwę „ludzką”, aplikacja rozwija ją do kodów ICAO. Mapowanie trzymać w pliku zasobów (`src/main/resources/type-families.json`), nie w kodzie.

| Wpis | Kody ICAO |
|---|---|
| A220 | BCS1, BCS3 |
| A319 | A319, A19N |
| A320 | A320, A20N |
| A321 | A321, A21N |
| A320 family | A318, A319, A19N, A320, A20N, A321, A21N |
| A330 | A332, A333, A338, A339 |
| A340 | A342, A343, A345, A346 |
| A350 | A359, A35K |
| A380 | A388 |
| Airbus (wszystkie) | suma powyższych |

Uwaga: **A220 ma kody BCS1/BCS3, nie „A2xx”** — łatwo to przeoczyć.
Musi też działać wpisanie dokładnego kodu (`A21N`) = tylko ten kod. Docelowo te same rodziny dla Boeinga/Embraera.

## Callsign → numer lotu

- Prefiks 3 litery = ICAO linii (`AAL` → `AA`, nazwa „American Airlines”).
- Słownik ICAO ↔ IATA ↔ nazwa w zasobach (`src/main/resources/callsign/data/airlines.csv`, format `icao,iata,name`, nazwa = reszta linii). Źródło startowe np. OpenFlights `airlines.dat` — bywa nieaktualne, więc plik ma być łatwy do ręcznej poprawy.
- Gdy nie da się zmapować (prywatne, wojsko, callsign ≠ numer lotu u niektórych linii) → kolumna „Nr lotu” pusta, callsign zostaje.

## Konfiguracja i sekrety

- Sekrety **nigdy w repo**. Plik ustawień w katalogu użytkownika: `~/.callsign/config.properties` (`opensky.clientId`, `opensky.clientSecret`, później `fr24.token`).
- Alternatywnie zmienne środowiskowe (`OPENSKY_CLIENT_ID`, `OPENSKY_CLIENT_SECRET`, `FR24_API_TOKEN`) — mają pierwszeństwo.
- `.gitignore`: `target/`, `.callsign/`, `*.properties` z sekretami, cache.
- Okno ustawień w UI do wpisania kluczy.

## Cache

**Zrobione 2026-12-21 (decyzja użytkownika, zastępuje plan niżej):** `cache/FlightCache`, `OpenSkySource.cached`.
- Plik `~/.callsign/cache/<ICAO>-departure.json` / `<ICAO>-arrival.json` = surowa odpowiedź OpenSky (wszystkie kawałki w jednej tablicy JSON) z ostatniego niepustego zapytania o to lotnisko i kierunek.
- Liczy się tylko **data pliku** (data modyfikacji, czas lokalny), nie okres, który obejmuje: zapytanie 20.12 → plik używany do 27.12 włącznie, 28.12 nowe zapytanie (`FRESH_DAYS = 7`). Przy okresie ≤ 7 dni i świeżym pliku wynik idzie z pliku (0 kredytów), nawet gdy wybrane daty są inne.
- 0 lotów → plik nie powstaje. Okres > 7 dni (kalendarz, max 14) → zawsze OpenSky, plik bez zmian.
- Pole „Wymuś nowe zapytanie” na pasku statusu (za źródłem): zawsze OpenSky, niepusty wynik ≤ 7 dni nadpisuje plik; odznacza się po udanym wyszukiwaniu.
- Przy starcie aplikacji usuwane **tylko własne pliki** starsze niż 7 dni (`<ICAO>-departure.json`/`-arrival.json`) i resztki zapisu (`write<cyfry>.tmp`), `FlightCache.OWN_FILES` — inne pliki w folderze historii zostają (poprawka 2026-12-21 po analizie agenta `analityk`: wcześniej `purge` kasował każdy stary plik w wybranym folderze). Zapis atomowy przez plik tymczasowy.
- **Zrobione 2026-12-21 (na Macu, gałąź `autoupdate`): wspólna historia przez OneDrive.** Kod: `FlightCache.KEY`/`chosen`/`dirFor`/`chosenMissing`, `Config.get(key)` (bez zmiennej środowiskowej), wiersz „Folder historii” w sekcji „Pliki” Ustawień (dawniej osobna sekcja `historySection`, od przebudowy Ustawień część `SettingsDialog.show`: pole tylko do odczytu, „Wybierz folder…” (`DirectoryChooser`) i „Domyślny”; zapis przy „Zapisz” — od 2026-12-21 wszystko w Ustawieniach zapisuje się przy „Zapisz”; `MainView` bierze nowy folder po zamknięciu Ustawień), czerwona podpowiedź (`hint error`), gdy wybranego folderu nie ma; teksty `history.*` w 7 językach. Niesprawdzone jeszcze: wygląd sekcji, synchronizacja OneDrive (daty modyfikacji, pliki `.tmp`). Pierwotny plan: Ustawienie „Folder historii” (`cache.dir` w `config.properties`, osobno na każdym komputerze, puste = `~/.callsign/cache`), np. `OneDrive\Callsign` na Windows i `~/Library/CloudStorage/OneDrive-…/Callsign` na Macu; synchronizację robi OneDrive, format plików i reguła 7 dni bez zmian. Bez limitu czasu (plik jest lokalny). Ustawienie opcjonalne i ogólne (decyzja użytkownika 2026-12-21, z myślą o dystrybucji): pole nazywa się „Folder historii”, bez słowa OneDrive (podpowiedź np. „folder w OneDrive/Dropbox, żeby historia była wspólna dla kilku komputerów”); kto go nie ustawi, ma historię lokalnie jak dziś. **Wybrany folder nie istnieje** (usunięty OneDrive, odłączony dysk, przeniesiony folder) → program używa `~/.callsign/cache`, a w Ustawieniach pokazuje informację, że wybranego folderu nie ma. Kodować na PC (Windows). Baza samolotów i lista typów **nie** są współdzielone. Komputery nie są używane jednocześnie → konflikty OneDrive nie są problemem. Odrzucone: katalog SMB na serwerze domowym (brak dostępu poza domem, ryzyko zawieszenia na `\\…`), folder `www` HA (publiczny). Do sprawdzenia przy wdrożeniu: czy OneDrive zachowuje datę modyfikacji i nie wysyła plików `.tmp`; folder ustawić na „Zawsze zachowuj na tym urządzeniu”.
- Domyślny okres: 3 dni (2026-12-21 najpierw zmieniony na 7, tego samego dnia przywrócony na 3 decyzją użytkownika — 7 dni = 120 kredytów), przyciski 1/3/7 zostają.

Pierwotny plan:

- Katalog `~/.callsign/cache/`.
- Odpowiedzi API cache'owane po kluczu (źródło, lotnisko, początek okna, koniec okna). Loty z przeszłości się nie zmieniają → cache bez wygasania dla zakończonych dni.
- Baza samolotów i słownik linii trzymane lokalnie, odświeżane ręcznie.
- Cel: nie marnować kredytów na powtórne zapytania.

## UI (JavaFX)

- Jedno okno: pola Lotnisko (ICAO, walidacja 4 znaki), Typ (ComboBox z rodzinami + wpis ręczny), Okres (DatePicker od/do, max 14 dni, lub szybkie 1/3/7 dni, domyślnie 3 — decyzja 2026-12-21), przycisk **Szukaj**.
- Tabela z sortowaniem po kolumnach, filtr tekstowy nad tabelą.
- W tekstach UI słowo „destynacja” zastąpione przez „przylot” (decyzja użytkownika 2026-12-18); filtr tekstowy: „callsign, lotnisko, typ, rejestracja”. Tak samo w pozostałych językach.
- Pola **Wylot** i **Przylot** (decyzja użytkownika 2026-12-18; pole „Przylot” dawniej „Destynacja (opcja)”):
  - wylot wypełniony (4 znaki) → odloty z tego lotniska; destynacja to filtr po początku kodu (`KORD`, `KL`), działa od razu, bez kredytów;
  - wylot pusty, destynacja z pełnym kodem ICAO → **szukanie odwrócone**: przyloty na to lotnisko (`flights/arrival`), pole wylotu filtruje po lotnisku wylotu (po początku kodu); oba wypełnione = odloty;
  - tryb ustala się przy „Szukaj”; w trybie przylotów kolumna „Przylot” → „Wylot”, kafelek „Przyloty” → „Wyloty”, grupowanie callsign + lotnisko wylotu + typ (`FlightRow.airport` = drugi koniec lotu), SimBrief z zamienionymi `orig`/`dest`; pomijane loty symetrycznie (wylot nieznany, równy lotnisku przylotu albo spoza `airports.csv`).
- Pasek statusu: tylko „Pobrano N lotów” (wszystkie odloty z OpenSky, przed filtrami); liczby pominiętych (bez typu/destynacji/linii) nie są pokazywane.
- Zapytania w tle (`Task`/`Service`), UI nigdy nie zamarza; przycisk Anuluj.
- Kopiowanie callsignu do schowka (dwuklik lub menu kontekstowe). Pojedyncze kliknięcie w zaznaczony wiersz go odznacza (2026-12-13).
- Podpowiedź nad kolumną „Przylot” (w trybie przylotów „Wylot”): kod + miasto i nazwa lotniska (`AirportDirectory`), po 500 ms, przez 10 s (pozostałe podpowiedzi: domyślne 1 s / 5 s) — decyzja 2026-12-13.
- Eksport wyniku do CSV.
- Języki UI (decyzja użytkownika 2026-12-12): CS, DE, EN (domyślny), ES, FR, IT, PL — wybór w Ustawieniach → „Wygląd”, lista alfabetycznie, zapis `ui.language` w `config.properties`; zmiana przebudowuje okno po zamknięciu ustawień, wyniki zostają. Teksty w `src/main/resources/callsign/i18n/messages*.properties` (plik bazowy = angielski), `config/I18n`. Tłumaczenia FR/IT/CS/DE do przejrzenia przez znającego język. Daty zawsze `yyyy-MM-dd`.
- Motyw dzień/noc: Ustawienia → „Wygląd”, `ui.theme` (`day`/`night`), `night.css` nakładany na `app.css`.
- **Okno Ustawień (decyzja użytkownika 2026-12-21):** jedna siatka (`SettingsDialog.Form`): etykiety po lewej, pola jednej szerokości (28 kolumn), przyciski w tym samym wierszu, podpowiedzi pod polem. Kolejność (zmiana 2026-12-21, decyzja użytkownika): **Wygląd → Dostęp do OpenSky → Pliki (Lista typów, Folder historii)**; Wygląd w jednej linii: etykieta „Motyw”, Dzień/Noc, a „Język” z listą przy prawej krawędzi siatki (`Form.wideRow`). Bez opisów pod listą typów i folderem historii (`types.info`, `history.info` usunięte); pod nimi tylko błędy (nie da się otworzyć pliku, wybranego folderu nie ma). Tylko „Zapisz” fioletowy. **Wszystko zapisuje się przy „Zapisz”** (klucze, folder historii, motyw, język); motyw działa od razu jako podgląd, „Anuluj”/zamknięcie go cofa; język zmienia się po zapisaniu, bez napisu o tym w oknie (usunięty 2026-12-21 na polecenie użytkownika: przesuwał zawartość i chował przyciski za krawędzią okna). „Zapisz” zawsze aktywny, puste wymagane pole klucza ma czerwoną ramkę (`.text-field.missing`), puste klucze nie są zapisywane. Podpowiedzi zawijają się i nie poszerzają okna (`SettingsDialog.hint`); długie ścieżki pokazują koniec, pełna ścieżka w podpowiedzi. Info o `config.properties` i zmiennych środowiskowych w podpowiedzi pól kluczy (`keys.tooltip`). Teksty skrócone w 7 językach.
- Przyciski (decyzja użytkownika 2026-12-21): lekko „wypukłe” — delikatny gradient z góry na dół (`-c-surface` → `-c-bg`, w nocy `-c-border` → ciemniej) i miękki cień; wciśnięty bez cienia. `app.css`/`night.css` `.button`; link-buttony bez cienia.
- „Marek Śliwiński · v<wersja>” (wersja z `version.properties`) w lewym dolnym rogu okna Ustawień, na wysokości przycisków Zapisz/Anuluj (lewe miejsce `ButtonBar`); w nagłówku głównego okna już nie ma (decyzja użytkownika 2026-12-19).
- macOS (decyzja użytkownika 2026-12-18): w systemowej belce menu na górze ekranu menu **Opcje → Ustawienia…** (⌘,), `MainView.macMenuBar`, `MenuBar.setUseSystemMenuBar`; przycisk „Ustawienia” w nagłówku zostaje. Menu z nazwą aplikacji („Callsign”) w JavaFX nie da się zmienić bez dodatkowej biblioteki (np. NSMenuFX).
- Pasek statusu po wyszukaniu: tylko „Pobrano N lotów”.
- Kafelki (decyzja 2026-12-13): **Kredyty OpenSky** (przycisk „Odśwież” w prawym górnym rogu, 30 kredytów) | **Loty** (= wiersze tabeli: callsign + destynacja + typ; dawne „Rejsy”) | **Linie lotnicze** | **Przyloty** (różne lotniska docelowe; w trybie przylotów **Wyloty** = różne lotniska wylotu; dawniej „Destynacje”, zmiana 2026-12-18). Liczą to, co widać po filtrach. Dawny kafelek z sumą pojedynczych przelotów usunięty. Liczby z twardą spacją jako separatorem tysięcy.
- Kod, nazwy klas i komentarze: angielski.

## Zasady pracy

- Najpierw działający pion: CLI/test, który dla `KPHX` + `A321` + ostatnie 7 dni wypisuje wynik z OpenSky. Dopiero potem UI.
- Testy jednostkowe dla: TypeFilter, mapowania callsign → nr lotu, grupowania, parsowania odpowiedzi (na zapisanych przykładowych JSON-ach w `src/test/resources`, bez sieci).
- **Żadnych prawdziwych danych OpenSky w repo** (regulamin 3(i), 3(iii)): w testach i przykładach tylko zmyślone `icao24`, rejestracje (`N…ZZ`), właściciele.
- Nie zgadywać szczegółów API — przy wątpliwości sprawdzić dokumentację i zapisać ustalenie w tym pliku (sekcja „Ustalenia”).
- Zmiany małymi commitami; projekt edytowany na dwóch komputerach, więc żadnych ścieżek absolutnych ani ustawień zależnych od systemu w repo.
- **Gałąź (decyzja użytkownika 2026-12-21, zastępuje pracę na `autoupdate`):** jedna gałąź **`main`**, praca bezpośrednio na niej. `autoupdate` scalona z `main` (fast-forward, `edc49d8`) i usunięta lokalnie i na GitHubie. **Na Macu przy pierwszej sesji:** `git switch main`, `git pull`, `git branch -D autoupdate`, `git fetch --prune --prune-tags`.
- **Wersja:** od 2026-12-21 liczy się od `pom.xml` (zob. „Wersje i instalator” → numeracja 0.9.x).
- Każde ustalenie z użytkownikiem od razu zapisywać w tym pliku (i w pamięci), nie czekać do końca sesji.
- **Agent `analityk`** (decyzja użytkownika 2026-12-21): `.claude/agents/analityk.md`, tylko `Read, Glob, Grep` — szuka wąskich gardeł wydajności i zwraca maks. 5 problemów (plik/linia, przyczyna, poprawka, ryzyko, pomiar; fakt vs przypuszczenie), niczego nie zmienia. Uruchamiany tylko na polecenie użytkownika. Poprawki wprowadza główna sesja po „koduj” albo agent `optymalizator`.
- **Agent `optymalizator`** (decyzja użytkownika 2026-12-21): `.claude/agents/optymalizator.md`, `Read, Glob, Grep, Edit, Write, Bash` — jedyny agent, który zmienia kod. Dostaje jedną zatwierdzoną optymalizację (zawsze z „koduj”), mierzy przed i po (klasa pomiarowa w folderze tymczasowym), dodaje test, `mvn -q package`; bez poprawy cofa własne zmiany. Nie robi commitów, nie zmienia `pom.xml`, tekstów UI ani wyglądu, nie odpytuje OpenSky. Commit robi główna sesja na „commit i push”, najlepiej po `recenzent`.
- **Agent `recenzent`** (decyzja użytkownika 2026-12-21): `.claude/agents/recenzent.md`, `Read, Glob, Grep, Bash` (Bash tylko `git status/diff/log/show` i `mvn -q test`) — sprawdza niezacommitowane zmiany albo wskazany commit przed „commit i push”: poprawność, wątki JavaFX, zgodność z CLAUDE.md (7 języków, brak prawdziwych danych OpenSky, brak ścieżek absolutnych i sekretów), testy; werdykt ZATWIERDZAM / DO POPRAWY. Niczego nie zmienia, uruchamiany tylko na polecenie użytkownika (zamiast `/code-review`).

## Kolejność prac

1. Szkielet Maven + JavaFX, build na Mac arm64 i Windows.
2. Config + OAuth2 OpenSky + wywołanie `flights/departure`.
3. Baza samolotów (pobranie, parsowanie, lookup po `icao24`).
4. TypeFilter + słownik linii + grupowanie.
5. Cache.
6. UI.
7. Eksport CSV, kopiowanie callsignu.
8. (Opcjonalnie) `Fr24Source`.

## Stan na koniec sesji 2026-12-13

- **Okrojona Java na `main`** (decyzja użytkownika 2026-12-14, połączone z gałęzi `slim-runtime`): instalator i `-Portable` z runtime z `jlink` (~49 MB zamiast ~151 MB, instalator 46 MB zamiast 65 MB). Przy problemach wracamy do pełnej Javy: usunąć krok `jlink` i `--runtime-image` z `build-installer.ps1` (wersja pełna = commit `a60ee1f`).
- Wersjonowanie wstrzymane (wersja 1.0.1); testy przez `build-installer.ps1 -Portable`.
- Czeka: mail do OpenSky o pisemną zgodę (użytkownik wysyła sam), potwierdzenie hipotezy o odnawianiu kredytów (sekcja „Odnowienie kredytów”), propozycje z dzisiejszej sesji niezrealizowane: ~~mniejsza baza samolotów~~ (zrobione 2026-12-21, sekcja „Baza samolotów OpenSky”), sprawdzanie aktualizacji z linkiem do flightsim.to.

## Stan na koniec sesji 2026-12-19

- **Automatyczna aktualizacja gotowa i przetestowana** (szczegóły: „Ustalenia” → „Aktualizacje”), połączona z `main`; gałąź `autoupdate` zostaje (lokalnie i na GitHubie) do usunięcia na polecenie użytkownika.
- Testy na dummy: 1.0.1 → 1.0.2 → 1.0.3 → 1.0.4 przez kafelek, cicha instalacja z restartem działa; zachowanie kafelka (po starcie, bursztyn, Tak/Nie) sprawdzone na 1.0.5, potem wycofanej.
- Stan u użytkownika: **zainstalowana 1.0.4** (testowa), `pom.xml` = 1.0.1 (wersji nie podnosimy — decyzja użytkownika 2026-12-19; 2026-12-21 na polecenie użytkownika podniesiona do 1.0.5 (powyżej zainstalowanej 1.0.4) przy zapisie wyników na dysku). Instalator 1.0.1 nie zainstaluje się na 1.0.4: do testów instalacji odinstalować Callsign albo budować testowe od 1.0.5 (`-Version`). Portable działa bez zmian.
- `dev-updates/` = 1.0.4 (`latest.json` + instalator); w `~/.callsign/config.properties` u użytkownika linia `update.source=C:/Projekty/Callsign/dev-updates` (usunąć, gdy wydania będą na GitHubie).
- Autor i wersja przeniesione z nagłówka do lewego dolnego rogu Ustawień (styl `hint`).
- Otwarte: okna błędów w Ustawieniach mają tytuł/nagłówek „Error” po angielsku (JavaFX) — zaproponowane tłumaczenie (`error` w 7 językach), czeka na decyzję. Publiczne wydanie nadal czeka na zgodę OpenSky.

## Stan na koniec sesji 2026-12-21

- **Gałąź `autoupdate`** (wtedy cała praca tutaj; od 2026-12-21 wieczorem już jedna gałąź `main`, zob. „Zasady pracy”). Wypchnięte commity: `b658cb9` zapis wyników na dysku + „Wymuś nowe zapytanie” + kalendarz do 14 dni + wersja 1.0.5, `e0070e1` i `edd9563` wygląd pola i domyślne 3 dni, `8764539` przyloty od wczoraj, ostatni commit z tymi notatkami.
- **Wersja w `pom.xml`: 1.0.5** (podniesiona na polecenie użytkownika, powyżej zainstalowanej testowej 1.0.4). Tagu brak, wersjonowanie przy „commit i push” nadal wstrzymane. _(Nieaktualne: od 2026-12-21 numeracja 0.9.x, zob. „Wersje i instalator”.)_
- **Zrobione dziś:** zapis wyników OpenSky na dysku na 7 dni (sekcja „Cache”, pliki w `~/.callsign/cache/`), pole „Wymuś nowe zapytanie” na pasku statusu (kolor akcentu jak „Odśwież”), kalendarz max 14 dni, domyślny okres 3 dni, w trybie przylotów przyciski 1/3/7 od wczoraj i usunięte komunikaty o przylotach (urywały się).
- **Zmierzone:** 7 dni odlotów = 120 kredytów (bez zmian względem poprzednich wersji).
- **Buildy u użytkownika:** portable 1.0.5 z wszystkimi zmianami (`target\dist\Callsign\Callsign.exe`). `dev-updates/` = instalator 1.0.5 **z wcześniejszego etapu** (bez koloru akcentu pola, z domyślnymi 7 dniami, z komunikatami o przylotach) — przed testem aktualizacji 1.0.4 → 1.0.5 przebudować: `pwsh -File build-installer.ps1 -Version 1.0.5`. Zainstalowana nadal 1.0.4; `update.source` w `config.properties` bez zmian.
- **Do sprawdzenia przez użytkownika:** drugie szukanie tego samego lotniska = 0 kredytów (wynik z pliku); wygląd pola w motywie dzień/noc; przyloty z 1/3/7 dniami.
- **Zasady dopisane dziś** („Zasady pracy” i pamięć): praca na `autoupdate`, wersję liczyć od zainstalowanej/testowej, każde ustalenie zapisywać od razu, nowe elementy UI w kolorach sąsiednich elementów.
- **Otwarte:** tytuł „Error” po angielsku w oknach błędów Ustawień (czeka na decyzję), brak oznaczenia w UI, że wynik pochodzi z pliku (nie było decyzji), połączenie `autoupdate` z `main` (na polecenie), publiczne wydanie czeka na zgodę OpenSky.

## Stan na koniec sesji 2026-12-21 (wieczór, Windows)

- **Jedna gałąź `main`** (`autoupdate` scalona fast-forward i usunięta lokalnie i na GitHubie). Ostatni commit z kodem: `5efc701`, tag `v0.9.1`.
- **Wersja: 0.9.1** (`pom.xml`). Numeracja od nowa od 0.9.0, każde „commit i push” ze zmianą kodu = +1 na trzeciej liczbie, instalator do `dev-updates/`, tag `v0.9.x` (zasady: „Wersje i instalator”). Stare tagi `v1.0.0`/`v1.0.1` usunięte; wydanie publiczne = 1.0.0.
- **U użytkownika:** zainstalowana **0.9.1** (1.0.4 odinstalowana, 0.9.0 zainstalowana ręcznie, aktualizacja 0.9.0 → 0.9.1 przez kafelek działa). `dev-updates/` = instalator 0.9.1 + `latest.json`; `update.source` w `config.properties` bez zmian.
- **Zrobione:** pobrany z Maca folder historii (`cache.dir`); Ustawienia przebudowane (jedna siatka, zapis przy „Zapisz”, Wygląd na górze w jednej linii z językiem po prawej, bez opisów pod listą typów/folderem historii, bez napisu o zmianie języka); wypukłe przyciski w obu motywach.
- **Do sprawdzenia przez użytkownika:** wygląd przycisków (także cień w fioletowym nagłówku) i Ustawień w motywie nocnym; synchronizacja folderu historii przez OneDrive (daty modyfikacji, pliki `.tmp`).
- **Na Macu przy pierwszej sesji:** `git switch main`, `git pull`, `git branch -D autoupdate`, `git fetch --prune --prune-tags`.
- **Otwarte:** tytuł „Error” po angielsku w oknach błędów Ustawień, brak oznaczenia w UI, że wynik pochodzi z pliku, publiczne wydanie czeka na zgodę OpenSky.

## Stan na koniec sesji 2026-12-26 (Windows)

- **Wersja 0.9.6**, bez zmian w kodzie w tej sesji. Opublikowana w folderze `Update` w OneDrive (instalator, jar dla Maca, `latest.json`); na PC zainstalowana 0.9.6 (z 0.9.4 przez kafelek).
- `update.source` na PC wskazuje OneDrive; `dev-updates/` opróżniony (pusty folder zostaje na wersje próbne).
- **Do sprawdzenia na Macu:** `git pull`; czy folder `Update` się zsynchronizował; aktualizacja przez kafelek w `/Applications` (jeśli jest tam już 0.9.6, dopiero przy następnej wersji).
- **Otwarte:** punkty „Otwarte” i „Do decyzji” w „Aktualizacje przez OneDrive” (w tym `git stash` na Macu), tytuł „Error” po angielsku w oknach błędów Ustawień, brak oznaczenia w UI, że wynik pochodzi z pliku, publiczne wydanie czeka na zgodę OpenSky.

## Wersja na Maca (zrobiona 2026-12-14 na Macu M1)

- `build-mac.sh` (odpowiednik `build-installer.ps1`), ikona `callsign.icns`; kod Javy i `pom.xml` bez zmian. Szczegóły budowy w sekcji „Wersje i instalator”.
- Przetestowana przez użytkownika `.app` z `--portable`: działa.
- `.dmg` zbudowany, ale nie instalowany (decyzja użytkownika 2026-12-14: instalacja na Macu dopiero po wyjściu Windows ze stanu rozwojowego).
- **Gatekeeper:** bez podpisu i notaryzacji (konto Apple Developer, 99 USD/rok) macOS blokuje start po dwukliku. Obejście: prawy przycisk → „Otwórz”; w nowszych macOS Ustawienia systemowe → Prywatność i ochrona → „Otwórz mimo to”. Opisać na flightsim.to, jak SmartScreen. Podpis — do decyzji użytkownika, na razie bez.
- **Tylko Apple Silicon:** build z M1 działa na Macach arm64. Intel wymaga osobnego builda (Mac Intel albo JDK/JavaFX x64) — do decyzji, na razie nie.
- Przy starcie JavaFX loguje `WARNING: Unsupported JavaFX configuration: classes were loaded from 'unnamed module'` (skutek jara z maven-shade) — nie przeszkadza.

## Do rozstrzygnięcia (stan 2026-12-13)

Na start sesji przedstawić użytkownikowi tę listę. Nic z niej nie robić bez decyzji i „koduj”.

1. **Publikacja na GitHubie (Release `v1.0.0`)** z `Callsign-Setup-1.0.0.exe` i opisem: instalacja, obejście ostrzeżenia SmartScreen („Więcej informacji” → „Uruchom mimo to”), jak założyć darmowe klucze OpenSky, źródła danych. Wydanie jest od razu publiczne. Repozytorium jest publiczne, ale dziś da się z niego pobrać tylko kod.
2. ~~Licencja~~ — zrobione 2026-12-13: `LICENSE.txt` (MIT + OpenSky + ODbL + składniki + brak gwarancji/powiązań) pokazywany w instalatorze do akceptacji (`--license-file`), `README.md` ze źródłami i wymaganym cytatem.
   **Blokada wydania (regulamin OpenSky, przeczytany 2026-12-13):** licencja danych tylko na „non-profit research and non-profit education”; punkt 1 i 3(vi): „Operational use of the REST API in any live product, service, or automated system also requires a written license, regardless of the entity’s non-profit status”. Publiczny Release dopiero po **pisemnej zgodzie OpenSky** (mail do contact@opensky-network.org, szkic w sesji 2026-12-13; użytkownik wysyła sam). Dane testowe zanonimizowane 2026-12-13; stare wartości zostały w historii gita (historii nie przepisano; ewentualne przepisanie to decyzja użytkownika).
3. **Podpis instalatora:** bez certyfikatu Windows pokazuje ostrzeżenie SmartScreen. Certyfikat kosztuje od kilkuset zł rocznie. Propozycja: na razie bez podpisu, obejście opisane w wydaniu.
4. **Sprawdzanie aktualizacji po uruchomieniu:** w tle `GET https://api.github.com/repos/Elmarqo/Callsign/releases/latest` (bez kluczy, bez kredytów OpenSky), przy nowszej wersji informacja w nagłówku „Dostępna wersja X — pobierz” z linkiem do wydania; bez sieci nic się nie pokazuje. Pełna automatyczna aktualizacja (pobranie i instalacja) odłożona. Do decyzji:
   - **A:** każda wersja (każdy „commit i push”) od razu jako wydanie na GitHubie,
   - **B (rekomendowane):** wersje rosną jak teraz, wydanie tylko na polecenie użytkownika (np. „wydaj”),
   - czy dodać w Ustawieniach przełącznik „Sprawdzaj aktualizacje” (domyślnie włączony).

   **ZASTĄPIONE 2026-12-13 (dystrybucja przez flightsim.to, punkt 5):** bez automatycznego pobierania i instalacji. Aplikacja tylko sprawdza numer najnowszej wersji (`releases/latest` na GitHubie, bez pobierania plików) i pokazuje „Dostępna wersja X” z linkiem do strony Callsign na flightsim.to; użytkownik pobiera i instaluje sam. Poniższe zasady zostają jako ustalenie na wypadek powrotu do automatycznych aktualizacji (zabezpieczenie 3 — 2FA na GitHubie — obowiązuje nadal).

   Zasady automatycznej aktualizacji (decyzja 2026-12-13, zastąpiona — patrz wyżej):
   - Ustalenie: SmartScreen ostrzega tylko o plikach z „Mark of the Web” (`Zone.Identifier`, dopisuje go przeglądarka itp.). Instalator zbudowany lokalnie albo pobrany przez `HttpClient` aplikacji go nie ma → instaluje się bez ostrzeżenia; instalacja per-user → bez UAC. Ostrzeżenie widzi tylko ktoś, kto pobiera pierwszą wersję przeglądarką.
   - Skutek: aktualizator uruchamia bez kontroli Windows to, co jest w Release na GitHubie → zabezpieczenia:
     1. pobieranie wyłącznie przez HTTPS z `github.com/Elmarqo/Callsign/releases`, sprawdzenie adresu i nazwy pliku (`Callsign-Setup-<wersja>.exe`) przed uruchomieniem;
     2. zawsze pytanie użytkownika przed instalacją („Dostępna wersja X — zainstalować?”), żadnych cichych aktualizacji bez zgody;
     3. weryfikacja dwuetapowa na koncie GitHub (po stronie użytkownika);
     4. później, opcjonalnie: własny podpis instalatora (klucz publiczny w aplikacji, plik z niepasującym podpisem odrzucany). Suma SHA-256 w tym samym wydaniu nie chroni (kto podmieni plik, podmieni sumę).
   - Aktualizacja wymaga **rosnących numerów wersji**: instalator z tym samym numerem Windows odrzuca (błąd MSI 1638, „inna wersja tego produktu jest już zainstalowana” — sprawdzone 2026-12-13 przy wstrzymanym wersjonowaniu).
   **ZASTĄPIONE 2026-12-19 (decyzja użytkownika; na `main` od 2026-12-19): pełna automatyczna aktualizacja** — patrz „Aktualizacje” w „Ustaleniach”.
5. **Dystrybucja przez flightsim.to (decyzja użytkownika 2026-12-13):** główny kanał dla użytkowników to https://flightsim.to/; GitHub zostaje dla kodu i jako źródło numeru najnowszej wersji (Release na GitHubie: sam kod albo też instalator — do decyzji). Wydanie nadal zablokowane do zgody OpenSky (punkt 2). Zasady flightsim.to (support, sprawdzone 2026-12-13):
   - pliki do pobrania **tylko `.zip` lub `.rar`** → paczka `Callsign-<wersja>.zip` z `Callsign-Setup-<wersja>.exe`, jak inne programy w kategorii Tools; `build-installer.ps1` tworzy ją obok instalatora w `target\dist`;
   - wszystko darmowe; darowizny dozwolone, płatne funkcje/aktualizacje nie;
   - zakaz uploadów będących tylko linkiem do innej strony; README/dokumenty nie jako osobne pozycje (mogą być w archiwum);
   - limit ok. 2,5–3 GB na plik (nas nie dotyczy).
   - Pobranie przeglądarką z flightsim.to dodaje „Mark of the Web” → ostrzeżenie SmartScreen przy **każdej** instalacji (także aktualizacji); obejście opisać na stronie Callsign na flightsim.to.
6. **Otwarte z planu (bez terminu):** ~~cache odpowiedzi OpenSky (krok 5)~~ — zrobione 2026-12-21 (sekcja „Cache”), eksport CSV (krok 7), źródło FR24, odmiana „Pobrano 1 lotów” po polsku, przejrzenie tłumaczeń CS/DE/FR/IT przez znających język.

## Ustalenia

_(dopisywać tu zweryfikowane fakty o API, decyzje i znane problemy)_

### OpenSky (dokumentacja REST, sprawdzone 2026-12-12)

- **Auth:** wyłącznie OAuth2 client credentials; Basic auth nie jest już akceptowany. Token żyje **30 min** (`expires_in`, domyślnie 1800 s). 401 = token wygasł → pobrać nowy i ponowić. Odświeżamy 30 s przed wygaśnięciem.
- **Bez logowania** `flights/departure` zwraca `403 You cannot access historical flights` (sprawdzone curl-em) → klucze są wymagane.
- **Kredyty** liczone osobno dla `/states`, `/tracks`, `/flights`. Koszt `/flights/*` zależy od liczby **dni kalendarzowych (UTC)** objętych oknem: < 24 h live = 4, 1–2 dni = 30, 3–10 dni = 60×N, 11–15 = 120×N, … Limit: 4000/dzień (konto standard), 8000 (aktywny feeder).
  - Wniosek: 7 dni jednym zapytaniem ≈ 420–480 kredytów, a 4 zapytania po 2 dni = 120. **Dzielić okno na kawałki po ≤ 2 dni UTC** (pasuje też do cache po zakończonych dniach — krok 5).
- Nagłówek `X-Rate-Limit-Remaining` = pozostałe kredyty (do paska statusu). 429 + `X-Rate-Limit-Retry-After-Seconds` przy wyczerpaniu.
- **Maks. okno `flights/departure` — niejasne:** dokumentacja pisze „must cover more than two days” (prawdopodobnie błąd w dokumentacji; przy arrivals stoi „not be larger than two days”). Do sprawdzenia na prawdziwym koncie. Przy dzieleniu na ≤ 2 dni problem znika.
- **Dane departures są na bieżąco** (sprawdzone 2026-12-12 ok. 10:00 UTC: w odpowiedzi lot z `firstSeen` 09:27 UTC tego dnia). Dzisiejszy dzień można odpytywać, ale nie cache'ować go na stałe.
- Zmierzony koszt: okno 1 pełnego dnia = 30 kredytów; okno „dziś od 00:00 do teraz” też = 30 (nie 4); okno ostatniej 1 godziny też = 30 (2026-12-13). Nie ma darmowego sposobu na odczyt kredytów — przycisk „Odśwież” w kafelku kredytów (`OpenSkySource.checkCredits`, EPWA, ostatnia godzina) kosztuje 30.
- Liczby w UI zawsze z twardą spacją jako separatorem tysięcy (`I18n.number`), niezależnie od języka (decyzja 2026-12-13). `X-Rate-Limit-Remaining` przychodzi przy 200.
- Kolejność rekordów w odpowiedzi nie jest posortowana po `firstSeen` — sortować samemu.
- Token: odpowiedź ma `expires_in=1800`, `token_type="Bearer"`.
- **Token i połączenia wspólne dla wyszukiwań (decyzja użytkownika 2026-12-24, wersja 0.9.5):** `source/OpenSkySession` — jeden `HttpClient` na proces i token jednej pary kluczy, tylko w pamięci; inne klucze = nowa sesja. `OpenSkySource.fromConfig` nadal tworzy nowy obiekt na każde szukanie. Po błędzie sieci lub anulowaniu następne zapytanie dostaje nowy `HttpClient` (stare połączenia mogą być martwe), token zostaje.
- Sprawdzone 2026-12-24 na prawdziwym koncie: OpenSky odpowiada po HTTP/1.1, drugie szukanie bez logowania i tym samym połączeniem; zapytanie z nieważnym tokenem = 401 i 0 kredytów.
- **Pola odpowiedzi potwierdzone** na prawdziwym zapytaniu, identyczne jak w `src/test/resources/opensky/departures-KPHX.json`: `icao24`, `firstSeen`, `estDepartureAirport`, `lastSeen`, `estArrivalAirport` (bywa `null`), `callsign` (ze spacjami na końcu), `estDepartureAirportHorizDistance`, `estDepartureAirportVertDistance`, `estArrivalAirportHorizDistance`, `estArrivalAirportVertDistance`, `departureAirportCandidatesCount`, `arrivalAirportCandidatesCount`.
- Skala: KPHX, 1 dzień = 622 odloty (wszystkie typy, w tym GA i biznesowe).

### Przyloty `flights/arrival` (dokumentacja, sprawdzone 2026-12-18)

- `GET /api/flights/arrival?airport=…&begin=…&end=…`, okno „must not be larger than two days”, 404 = brak lotów. Pola odpowiedzi dokumentacja nie wymienia (tabela pusta na stronie) — przyjęte jak w `departure`, **niesprawdzone na prawdziwym koncie**.
- Dokumentacja: „arrivals are updated by a batch process at night, i.e., only arrivals from the previous day or earlier are available”. Przy `departure` takiej uwagi nie ma (i odloty są na bieżąco). Dlatego w trybie przylotów okno kończy się o 00:00 UTC dziś (dzisiejszy dzień nie jest odpytywany, nie marnuje kredytów); okres tylko z dzisiaj = błąd w formularzu. **Zmiana 2026-12-21 (decyzja użytkownika):** komunikaty o przylotach (czerwony „tylko do wczoraj” i szary „przetwarza nocą”) usunięte — urywały się; w trybie przylotów przyciski 1/3/7 dni liczą się od wczoraj (`MainView.rangeEnd`), przełączenie trybu przesuwa zaznaczony zakres. Okres z kalendarza z dzisiejszym dniem: dzisiaj nadal pomijany po cichu. Do sprawdzenia, czy dane rzeczywiście pojawiają się dopiero po nocy.
- Koszt jak dla `departure` (te same kawałki po ≤ 2 dni UTC; 7 dni = 120, przy oknie do wczoraj zwykle tyle samo).

### Baza samolotów OpenSky (sprawdzone 2026-12-12)

- Pliki w publicznym buckecie S3: `https://s3.opensky-network.org/data-samples/metadata/` (listing: `?list-type=2&prefix=metadata/`). Stary link `opensky-network.org/datasets/metadata/aircraftDatabase.csv` przekierowuje tam.
- README w buckecie: **kompletne są tylko miesięczne `aircraft-database-complete-YYYY-MM.csv`**; `aircraftDatabase.csv` (dzienny) i `aircraftDatabase-YYYY-MM.csv` są niekompletne i mają inny układ kolumn.
- Najnowszy kompletny zrzut na dziś: **`aircraft-database-complete-2025-08.csv`** (108 MB, 616 675 wierszy) — ponad rok stary, nowsze samoloty brak. Aplikacja przy pobieraniu wybiera najnowszy zrzut z listingu.
- Format: 32 kolumny, nagłówek w apostrofach (`'icao24'`, `'typecode'`, `'registration'`, `'model'`, `'operatorIcao'`, …). Cudzysłów = `'`, w środku `''` (np. `'VAN''S'`), pola w cudzysłowie mogą zawierać przecinki i **znaki nowej linii**. Pola bez cudzysłowu występują (np. `a0de99`, `A321`).
- Pokrycie: KPHX 2026-12-11 — **550 z 622 lotów (88%) ma typ**; 72 bez typu (brak w bazie lub pusty `typecode`).
- Lokalna kopia: `~/.callsign/aircraft-database.csv`; wczytanie ~1,6 s (587 tys. wpisów z typem lub rejestracją).
- **Okrojona baza (decyzja użytkownika 2026-12-21, po analizie agenta `analityk`):** po każdym pobraniu pełny plik jest czytany raz, a wynik zapisany atomowo do `~/.callsign/aircraft-slim.csv` (`icao24,typecode,registration`, bez cudzysłowów — przecinek/nowa linia w wartości → spacja; ~9,7 MB). Start czyta okrojony plik, jeśli nie jest starszy od pełnego (`AircraftDatabase.load()`); uszkodzony albo starszy → odtwarzany z pełnego. Pełny plik zostaje na dysku (z niego odtwarzana jest kopia). Pomijane są samoloty bez typu (ich loty i tak nie są pokazywane): 515 399 wpisów zamiast 587 322; `DeparturesCli` nie pokazuje już rejestracji lotów bez typu. **Zmierzone:** wczytanie przy starcie (zimna JVM) ~1,8 s → ~0,1 s; pamięć bazy ~98 MB → ~88 MB (dalsza oszczędność wymagałaby kluczy `int` zamiast `String`, niezrobione).
- **Przerywanie wczytywania (decyzja użytkownika 2026-12-21, punkt 3 analityka):** `Task.cancel()` przerywa wątek, a pętle czytania bazy (pełnej i okrojonej) co 10 000 wierszy sprawdzają przerwanie (`AircraftDatabase.stopIfCancelled`, `InterruptedIOException`). Dzięki temu np. zmiana języka w trakcie wczytywania nie zostawia starego wczytywania pracującego obok nowego. Sprawdzone 2026-12-21: Java 21 na Windows czyta plik mimo przerwania wątku (bez wyjątku), więc sprawdzanie w pętli jest potrzebne; każdy wyjątek przy przerwanym wątku = anulowanie, nie uszkodzona kopia (uwaga agenta `recenzent`).

### Dzielenie okna na kawałki (zmierzone 2026-12-12)

- `OpenSkySource.departures` dzieli okno na kawałki mieszczące się w 2 dniach UTC (koniec kawałka −1 s, żeby nie dotknąć trzeciego dnia). **7 dni = 4 zapytania = 120 kredytów** (zmierzone: 3850 → 3730), zamiast ~480 jednym zapytaniem.
- Potwierdzone ponownie 2026-12-21 przez użytkownika (wersja 1.0.5): 7 dni odlotów = 120. Wcześniejsze wrażenie „60 za 7 dni” to najpewniej okres 3 dni (dawny domyślny).
- KPHX, 6–12.12 (7 dni): 4190 lotów, 478 bez typu, 121 bez destynacji, 1329 grup callsign+destynacja.

### Kredyty — pozorna niezgodność (wyjaśniona 2026-12-12)

- Raz spadek był większy niż koszt zapytania (150 zamiast 30), bo w tym samym czasie użytkownik szukał w uruchomionej aplikacji — kredyty są wspólne dla konta. Kolejny pomiar w spokoju: 1 dzień = 30 (3190 → 3160). Koszty z sekcji wyżej obowiązują.

### Odnowienie kredytów (zaobserwowane 2026-12-13)

- Dokumentacja podaje tylko „Daily” (bez godziny). Obserwacja: **o północy (UTC ani lokalnie) nic się nie dzieje** (12.12 20:40 UTC: 1510; 13.12 rano: 1480).
- **Pełny reset do 4000 jednorazowo** (nie stopniowy zwrot) między 09:29 a 10:15 UTC 13.12 (1420 → 4000; o 10:15 UTC 3940 po dwóch „Odśwież”). Pierwsze płatne zapytania na koncie: 12.12 ok. 09:58–10:11 UTC.
- Hipoteza: pula odnawia się **~24 h po pierwszym zapytaniu „dnia”** (okno startuje z pierwszym zużyciem), a nie o stałej godzinie. Do potwierdzenia przy kolejnym resecie (spodziewany 14.12 ok. 10:15 UTC, jeśli okno liczy się od pierwszego zapytania po resecie).

### Słownik lotnisk (2026-12-13)

- `src/main/resources/callsign/data/airports.csv` (`icao,label`, etykieta = reszta linii): z OurAirports `airports.csv` (https://davidmegginson.github.io/ourairports-data/airports.csv, **domena publiczna**). Zostawione: 4-literowe kody ICAO (`icao_code`, inaczej `ident`) lotnisk large/medium albo z `scheduled_service=yes` — 5800 pozycji, ~150 KB. Etykieta: miasto (bez nawiasów) + nazwa bez „International Airport”/„Airport” itp.; miasto pomijane, gdy już jest w nazwie. Nazwy po angielsku/lokalnie, nie tłumaczone.
- Używane w podpowiedzi nad kolumną „Przylot”/„Wylot” (`AirportDirectory.describe`: „LIRF – Rome–Fiumicino Leonardo da Vinci”, nieznane = sam kod).
- **OpenSky zwraca identyfikatory OurAirports, nie zawsze ICAO** (2026-12-15): nowe lotniska mają `ident` typu `IN-0276` (= `VANM` Navi Mumbai). `airport-aliases.csv` (`ident,icao`, 213 pozycji: lotniska z `airports.csv`, których `ident` ≠ ICAO; ICAO z `icao_code`, inaczej `gps_code`) — `AirportDirectory.toIcao` zamienia lotnisko wylotu i destynację w `OpenSkySource.parseDepartures`. Niesprawdzone: czy zapytanie `flights/departure` z `airport=VANM` działa, czy OpenSky zna tylko `IN-0276`.

### Słownik linii

- `airlines.csv` wygenerowany z OpenFlights `airlines.dat` (ODbL): 5774 kody ICAO; przy duplikatach wygrywa wpis aktywny z kodem IATA. Część linii nie ma IATA (np. `ENY` Envoy) → „Nr lotu” puste. Brakuje niektórych operatorów (np. `WSN`).
- Callsign → linia: `^[A-Z]{3}\d[A-Z0-9]*$`; nr lotu tylko gdy po prefiksie same cyfry (zera wiodące usuwane: `AAL0123` → `AA123`).

### SimBrief (dokumentacja Navigraph, sprawdzone 2026-12-12)

- Oficjalne API generowania planu wymaga **klucza API od SimBrief** (na wniosek, opisane pod strony WWW) i formularza POST przez ich JS; warunki Navigraph (Developer ToS) ograniczają użycie do symulatorów, wymagają m.in. weryfikacji konta Navigraph użytkownika.
- Udokumentowane nazwy pól: `orig`, `dest`, `type`, `airline`, `fltnum`, `callsign`, `reg`, `route`, `date`, `deph`/`depm`.
- **Nieudokumentowane:** `https://www.simbrief.com/system/dispatch.php?orig=…` przekierowuje (302) z zachowaniem parametrów na `https://dispatch.simbrief.com/options/custom?orig=KPHX&dest=KORD&type=A21N&airline=AAL&fltnum=1234` (strona odpowiada 200). **Pola się wypełniają — potwierdzone przez użytkownika 2026-12-12** (zalogowany w SimBrief w przeglądarce). Używane przez przycisk „SimBrief” w tabeli (`core/SimBrief`).
- Dostęp deweloperski Navigraph (client ID/secret) jest **osobny od subskrypcji użytkownika**: mail do dev@navigraph.com z opisem aplikacji, akceptuje zespół Navigraph (darmowe, kwalifikacja projektów hobbystycznych nie jest opisana). Logowanie użytkowników w aplikacji desktopowej: Device Authorization Flow. Subskrypcja użytkownika daje aktualne dane nawigacyjne (AIRAC) „w jego imieniu”, ale nie zastępuje kluczy deweloperskich ani klucza SimBrief API (zgłoszenie przez support SimBrief).
- Pobranie ostatniego OFP użytkownika: `https://www.simbrief.com/api/xml.fetcher.php?username=…` (`&json=1`), bez klucza.
- OpenSky nie daje trasy (waypointów) — tylko lotnisko wylotu i szacowaną destynację; trasę układa SimBrief.

### Wersje i instalator (od 2026-12-12, decyzja użytkownika: jak w Libra)

- Numer wersji tylko w `<version>` w `pom.xml`; okno czyta go z `src/main/resources/callsign/version.properties` (filtrowany przez Mavena). Wydanie publiczne będzie **1.0.0** (tag `v1.0.0`).
- **Numeracja do wydania (decyzja użytkownika 2026-12-21, zastępuje wstrzymanie z 2026-12-13 i dawną regułę 1.0.x):** start **0.9.0**. Przy każdym „commit i push” ze zmianą kodu Claude sam podnosi trzecią liczbę o 1 **bez ograniczenia** (0.9.9 → 0.9.10 → 0.9.11 …), publikuje instalator i jar dla Maca do folderu z `update.source` (`pwsh -File build-installer.ps1 -Version <nowa wersja>`, ta sama co w `pom.xml`; tylko na PC), żeby zainstalowana kopia u użytkownika zaktualizowała się sama, robi commit, tag `v0.9.x` z opisem i wypycha gałąź oraz tag. Zmiany samej notatki bez zmiany działania: bez nowej wersji. Wypchniętych tagów nie przesuwać. Wydanie publiczne = **1.0.0**.
- Stare tagi `v1.0.0` i `v1.0.1` (bez wydań) usunięte 2026-12-21 lokalnie i na GitHubie, żeby wydanie 1.0.0 dostało świeży tag. **Na Macu przy pierwszej sesji:** `git fetch --prune --prune-tags` (inaczej `git push --tags` stamtąd wypchnie je z powrotem).
- Zainstalowana testowa 1.0.4 odinstalowana przez użytkownika 2026-12-21 (Windows nie instaluje niższej wersji na wyższą); od teraz instalacja 0.9.x (od 0.9.6 z folderu w OneDrive, wcześniej z `dev-updates/`).
- Wersja testowa bez instalacji (decyzja użytkownika 2026-12-13: na czas testów przy „zbuduj” tylko ona, instalator i zip na wyraźne polecenie): `pwsh -File build-installer.ps1 -Portable` → `target\dist\Callsign\Callsign.exe` (folder z `app` i `runtime`, uruchamiany wprost; dane wspólne z instalacją w `~/.callsign`).
- Instalator: `pwsh -File build-installer.ps1` → `target\dist\Callsign-Setup-<wersja>.exe` (jpackage, instalacja tylko dla użytkownika bez uprawnień administratora, skróty w menu Start i na pulpicie, wbudowana Java, stały `--win-upgrade-uuid`, więc nowa wersja zastępuje starą). Skrypt przerywa, gdy działa `Callsign.exe`.
- **Do zrobienia przy następnej budowie instalatora (decyzja użytkownika 2026-12-15):** wybór ścieżki instalacji w instalatorze (`--win-dir-chooser`), domyślnie `%LOCALAPPDATA%\Programs\Callsign`. Instalacja zostaje per-user (`--win-per-user-install`): bez UAC, aktualizacje bez zmian; użytkownik może wybrać dowolny folder z prawem zapisu (nie `Program Files`). `Program Files` odrzucone, bo wymaga administratora. Do sprawdzenia: czy jpackage pozwala ustawić domyślnie `Programs\Callsign` (dziś per-user instaluje do `%LOCALAPPDATA%\Callsign`); jeśli wymaga to własnego szablonu WiX — zostać przy `%LOCALAPPDATA%\Callsign`. Dane użytkownika zostają w `~/.callsign`.
- Wymaga **WiX Toolset 3.14** (jpackage z JDK 21 nie obsługuje WiX 4+). Instalacja przez winget wymaga administratora i .NET 3.5, więc użyte są rozpakowane binaria `wix314-binaries.zip` z github.com/wixtoolset/wix3 w `%USERPROFILE%\tools\wix314` (skrypt dopisuje je do PATH tylko na czas budowy). Na drugim komputerze z Windows trzeba je rozpakować tak samo.
- Wydawca w instalatorze: `Marek Sliwinski` bez polskich znaków (WiX 3 zapisuje MSI w stronie kodowej 1252, „Ś” daje błąd light 311).
- Ikona instalatora i exe: `callsign.ico` (z ikon PNG aplikacji).
- **Mac** (tylko na Macu, jpackage buduje wyłącznie dla bieżącego systemu): `./build-mac.sh --portable` (albo `-p`) → `target/dist/Callsign.app` (~61 MB, w tym runtime ~51 MB; ~16 s); `./build-mac.sh` → `target/dist/Callsign-Setup-<wersja>.dmg` (~45 MB, z licencją) + `target/dist/Callsign-Mac-<wersja>.zip` dla flightsim.to (nazwa z „Mac”, żeby nie kolidowała z zipem z Windows). Ten sam `jlink` co na Windows, `--mac-package-identifier io.github.elmarqo.callsign`. Skrypt przerywa, gdy działa Callsign. `mvn clean` usuwa poprzednią `.app`.
- Ikona Maca `callsign.icns`: z `src/main/resources/callsign/ui/icons/icon-*.png` przez `iconutil -c icns` (rozmiary 16–256 z @2x; bez 512 — brak PNG, macOS sam skaluje).

### Aktualizacje (decyzja użytkownika 2026-12-19; połączone z `main` tego dnia)

- flightsim.to: pierwsza instalacja i powiadomienia dla obserwujących (Subscribe), ale **brak publicznego API** (zapowiadane, niewydane) → nie nadaje się na źródło aktualizacji. Źródło: wydania na GitHubie.
- `update/Updater`: po starcie w tle `GET https://api.github.com/repos/Elmarqo/Callsign/releases/latest`; nowsza wersja (`tag_name` `vX.Y.Z`, porównanie liczbowe) → kafelek „Aktualizacja X” obok „Ustawienia”, bursztynowe tło (wariant A z makiet, decyzja użytkownika 2026-12-19). Pokazuje się dopiero po zakończeniu startowego wczytywania bazy samolotów (udanym lub nie); potem zawsze aktywny — „Tak” w trakcie wyszukiwania/pobierania bazy przerywa je (decyzja użytkownika 2026-12-19). Bez sieci / 404 nic.
- Klik: pytanie „Zainstalować wersję X?” (przyciski Tak/Nie z tłumaczeń `yes`/`no`; wbudowane YES/NO JavaFX są w języku systemu i bez PL/CS) → pobranie `Callsign-Setup-X.exe` (Mac: `Callsign-X.jar`; tylko HTTPS z `github.com/Elmarqo/Callsign/releases/download/` i dokładnie ta nazwa) do `%TEMP%\callsign-update` z postępem na pasku statusu (Anuluj działa) → `install.ps1` (ukryty PowerShell) czeka na koniec procesu, uruchamia instalator z `/passive` (sam pasek postępu, bez licencji), potem uruchamia Callsign (na Macu `install-mac.sh`, zob. „Aktualizacje przez OneDrive”). Aplikacja wychodzi zaraz po starcie skryptu.
- Automatyczna instalacja (`Updater.canInstall`): na Windows wersja zainstalowana (`jpackage.app-path` ustawiony i brak pliku `app\portable`, który `build-installer.ps1 -Portable` tworzy), od 0.9.6 także `Callsign.app` na Macu, jeśli użytkownik może ją zmieniać. Portable na Windows, jar i aplikacja uruchomiona wprost z `.dmg` → kafelek otwiera `html_url` wydania.
- **Sprawdzone 2026-12-19** (aktualizacja 1.0.1 → 1.0.2 z `dev-updates`): instalator jpackage przekazuje `/passive` do msiexec — sam pasek postępu, bez kreatora i licencji; Callsign uruchamia się sam po instalacji.
- **Uwaga:** `build-installer.ps1 -Version X` od 0.9.6 publikuje do prawdziwego folderu z `update.source` (OneDrive) i usuwa z niego starszą wersję. Wersję próbną (dummy) budować tylko z innym folderem: w tym samym oknie `$env:CALLSIGN_UPDATE_SOURCE = "$PWD/dev-updates"` (folder musi istnieć; `dev-updates/` jest w `.gitignore`), a testowaną aplikację uruchomić z tą samą zmienną. Lokalne pliki akceptowane tylko z `update.source`.
- **Sprawdzone 2026-12-21 na nowej numeracji:** zainstalowana 0.9.0 zaktualizowała się przez kafelek do 0.9.1 (`dev-updates/`).
- Wydania wymagają rosnących wersji (wariant B: na „wydaj”); publiczne wydanie nadal czeka na zgodę OpenSky. Konto GitHub z passkey.

### Aktualizacje przez OneDrive (zakodowane 2026-12-24 na Macu, decyzja użytkownika)

Cel: do czasu zgody OpenSky aktualizacje tylko dla użytkownika, na PC i Macu, bez publicznych wydań. Repozytorium zostaje publiczne (sam kod, bez instalek). Po zgodzie: usunąć `update.source`, aplikacja wraca do wydań na GitHubie.

- **Folder:** `…/01 Projekty/Programowanie/Callsign/Update` w OneDrive (obok `Historia`), wskazany przez `update.source` w `~/.callsign/config.properties` osobno na każdym komputerze (ukośniki `/`); „Zawsze zachowuj na tym urządzeniu”. Na Macu ustawiony 2026-12-24 (`OneDrive-Osobisty`), na PC 2026-12-26 (`C:/Users/…/OneDrive/…`, zamiast `dev-updates`).
- **Publikowanie na PC dla obu systemów:** `pwsh -File build-installer.ps1 -Version <wersja>` → do folderu z `update.source` (bez tego ustawienia: `dev-updates/`) (wskazany folder musi istnieć, sprawdzane przed budową; zmienna `CALLSIGN_UPDATE_SOURCE` ma pierwszeństwo jak w aplikacji) trafiają `Callsign-Setup-<wersja>.exe`, `Callsign-<wersja>.jar` (JavaFX `mac-aarch64`, `-Djavafx.platform`) i na końcu `latest.json`; starsze pliki obu rodzajów są usuwane.
- **`latest.json`:** format GitHuba; plik leży zawsze obok niego, link (ścieżka z PC) czytają tylko wersje do 0.9.5. Pole `digest` (`sha256:…`, jak w API GitHuba) jest wymagane przy `update.source`: kafelek pojawia się dopiero, gdy cały plik jest zsynchronizowany (`Updater.complete`); sprawdzane tylko przy starcie aplikacji. Suma sprawdzana też po pobraniu (tekst `update.damaged` w 7 językach).
- **Mac:** `install-mac.sh` po wyjściu z aplikacji robi kopię `Callsign.app` obok niej, podmienia jar i numer w `Info.plist`, podpisuje lokalnie (bez tego macOS uznaje aplikację za uszkodzoną), sprawdza podpis, zamienia miejscami i uruchamia. Błąd = zostaje i uruchamia się stara wersja, a pasek statusu mówi o tym raz (plik `failed`, `Updater.takeFailure`, tekst `update.oldKept`). Gdyby nie dało się jej odłożyć na miejsce, rusza z ukrytego folderu `.callsign-update.*` obok; resztki sprząta następna aktualizacja. Po nagłym wyłączeniu komputera w chwili zamiany trzeba ją stamtąd przenieść ręcznie. Log: `callsign-update/install.log` w katalogu tymczasowym użytkownika.
- **Mac nadal potrzebny:** pierwsza instalacja wersji z tą funkcją (ręcznie), zmiana wbudowanej Javy (także nowe moduły `jlink`), ikony lub sposobu pakowania, `.dmg` do publicznego wydania.
- **`build-mac.sh` dla wersji 0.x:** `jpackage` na macOS odrzuca numer zaczynający się od 0, więc skrypt pakuje jako 1.0.0, wpisuje właściwy numer i podpisuje ponownie; `.app` i `.dmg` sprawdzone.
- **Sprawdzone 2026-12-24 na Macu:** kopia aplikacji 0.9.5 sama zaktualizowała się do 0.9.6 z folderu ze spacją w ścieżce i uruchomiła ponownie (kod aktualizacji wywołany bez okna, jar zbudowany na Macu z `-Djavafx.platform=mac-aarch64`).
- **Sprawdzone 2026-12-26 na PC:** `build-installer.ps1 -Version 0.9.6` publikuje do folderu w OneDrive (sumy z `latest.json` zgodne, jar dla Maca ma biblioteki macOS); zainstalowana 0.9.4 zaktualizowała się przez kafelek do 0.9.6.
- **Niesprawdzone:** uruchomienie na Macu jara zbudowanego na PC, na Macu kliknięcie kafelka i aktualizacja w `/Applications`, nieudana aktualizacja na Macu, synchronizacja OneDrive między komputerami.
- **Otwarte (uwagi agenta `analityk`, 2026-12-24):** „Anuluj” nie przerywa kopiowania z folderu, a szybka druga próba pisze do tego samego pliku (możliwy fałszywy błąd); brak postępu przy kopiowaniu; wersja portable niepotrzebnie liczy sumę pliku przy starcie.
- **Odrzucone / odłożone:** prywatne repozytorium z kluczem GitHub, GitHub Actions (przy publicznym repozytorium wyniki mogą pobrać inni).
- **Do decyzji:** zmiany odłożone na Macu w `git stash` (zmniejszanie głównego okna — `CallsignApp.fitMinSize`; zawijanie podpowiedzi w Ustawieniach — `SettingsDialog.wrapOnly`, sprawdzić, czy po przebudowie Ustawień jeszcze potrzebne) — osobna wersja.

### Uruchamianie

- GUI: `mvn javafx:run`
- CLI

`mvn -q compile exec:java -Dexec.mainClass=callsign.DeparturesCli -Dexec.args="KPHX 1"` (lotnisko, liczba pełnych dni UTC).
