# Jak działa Strażnik Baterii

🇬🇧 [English](DETAILS.md) · 🇵🇱 Polski · [← README](../README.pl.md)

## Ocena podejrzanych

Ocena to suma sześciu składowych. Te same dane zawsze dają ten sam wynik. Niedostępne źródło liczy się jako zero i jest
pokazane jako „brak danych”, więc bez Shizuku ocena może być zaniżona, ale nigdy zawyżona.

| Składowa | Punkty | Komplet punktów przy |
|---|---|---|
| Zużycie przy zgaszonym ekranie | 35 | 0,5% baterii na godzinę |
| Wakelocki | 20 | 10% czasu zgaszonego ekranu |
| Alarmy budzące telefon | 15 | 12 na godzinę |
| Zadania w tle | 10 | 20 na godzinę; powtarzające się przekroczenia czasu, błędy albo awarie dają co najmniej 6 |
| Procesor teraz | 10 | 15% |
| Wyjątek z optymalizacji baterii | 10 | tylko gdy pozostałe składowe dają razem co najmniej 15 |

Od 60 punktów ryzyko jest wysokie, od 30 średnie. Aplikacji poniżej 10 punktów nie ma na liście.

## Ograniczanie aplikacji

Karta aplikacji ma dwa profile i osobne przełączniki. Z tych samych profili korzysta ograniczanie kilku aplikacji naraz na stronie Podejrzani.

| Profil | Co robi |
|---|---|
| **Bezpieczne ograniczenie w tle** | wyłącza `RUN_ANY_IN_BACKGROUND`, ustawia kubełek *rare* |
| **Mocne ograniczenie + Force stop** | dodatkowo usuwa wyjątek z Doze, wyłącza `RUN_IN_BACKGROUND`, ustawia kubełek *restricted* i zatrzymuje aplikację |

- Przed zmianą aplikacja odczytuje obecny stan. Gdy się to nie uda, niczego nie zmienia, bo nie byłoby jak tego cofnąć.
- Każdy krok ma własny wpis w historii zmian, a wynik sprawdza ponowny odczyt stanu.
- Nigdy nie są ograniczane: ekran główny, klawiatury, domyślne aplikacje telefonu i SMS, usługi dostępności, aplikacje zegarków,
  opasek i Android Auto, aplikacja z najbliższym budzikiem, Shizuku ani kluczowe usługi systemu i producenta.

## Uprawnienia

Dane o baterii są w Androidzie chronione uprawnieniami systemowymi, których zwykła aplikacja nie może dostać.
Skrypt [`setup_permissions.sh`](../setup_permissions.sh) nadaje je jednorazowo przez ADB:

| Uprawnienie | Po co |
|---|---|
| `DUMP`, `BATTERY_STATS`, `PACKAGE_USAGE_STATS` | odczyt `dumpsys batterystats` i `cpuinfo` |
| `WRITE_SECURE_SETTINGS`, `WRITE_SETTINGS` | akcje: jasność, wygaszanie, skanowanie Wi-Fi/BT |
| `POST_NOTIFICATIONS` | alerty baterii i powiadomienia monitora ładowania |
| `INTERACT_ACROSS_USERS` | nazwy aplikacji z Private Space lub profilu służbowego (opcjonalnie; bez niego widać numery UID) |
| `SYSTEM_ALERT_WINDOW` | pływająca nakładka (opcjonalnie; aplikacja może też o nie poprosić) |
| wyjątek z optymalizacji baterii | uruchamianie monitora ładowania z tła po podłączeniu ładowarki |

Uprawnienia przetrwają restart telefonu. Trzeba je nadać ponownie tylko po odinstalowaniu aplikacji.

> **OnePlus / OPPO / realme:** przed uruchomieniem skryptu włącz w Opcjach programisty
> **„Wyłącz monitorowanie uprawnień”**. Bez tego system odrzuci polecenia ADB.
> Po nadaniu uprawnień przełącznik można z powrotem wyłączyć.

### Bez komputera

[Shizuku](https://shizuku.rikka.app/) da się uruchomić na samym telefonie przez **Debugowanie bezprzewodowe**
(Opcje programisty), bez komputera. Ekran **Konfiguracja** (ikona klucza u góry) prowadzi krok po kroku: instalacja Shizuku,
uruchomienie, zgoda, a na końcu **„Nadaj przez Shizuku”**. Aplikacja wykonuje przez Shizuku te same polecenia co `setup_permissions.sh`.
Uprawnienia zostają po wyłączeniu Shizuku i po restarcie. Nawet bez tego, dopóki Shizuku działa, Diagnoza czyta przez
nie `dumpsys batterystats`, więc działa bez uprawnienia `DUMP`. Uwaga o OnePlus / OPPO / realme powyżej dotyczy też tej drogi.

### Co daje Shizuku

Gdy [Shizuku](https://shizuku.rikka.app/) działa, aplikacja może też:

- od razu ograniczać i zatrzymywać aplikacje (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`) i to cofać;
  bez Shizuku otwiera ekran ustawień danej aplikacji, a zmianę wprowadzasz ręcznie,
- odczytać kubełki czuwania i bieżące użycie procesora do oceny podejrzanych oraz pokazać listę **najbardziej obciążających procesów**.
  Android nie pozwala zwykłym aplikacjom odczytać `dumpsys cpuinfo`, nawet z uprawnieniem `DUMP`,
- blokować aplikacji dane komórkowe w tle (`cmd netpolicy`) i to cofać. Wcześniejsze „nieograniczone użycie danych” jest zapamiętane i przywracane,
- wyzerować statystyki baterii (`dumpsys batterystats --reset`), żeby zmierzyć skutek zmian bez pełnego ładowania. To jedyna akcja, której nie da się
  cofnąć, więc aplikacja najpierw pyta i zapisuje ostatni wynik do porównania.

## Powiadomienia

Sprawdzane razem z próbką historii, co około 15 minut, więc nie budzą telefonu częściej. Progi ustawisz w **Ustawienia → Powiadomienia**.

| Alert | Kiedy |
|---|---|
| Szybkie zużycie | co najmniej 2 godziny przy zgaszonym ekranie i 4% zużycia w ostatnich 8 godzinach, powyżej 1,5, 2 albo 3%/h; najwyżej co 12 godzin |
| Gorący telefon | powyżej 42, 45 albo 48 °C bez ładowania; najwyżej co 3 godziny |
| Nie wystarczy do rana | po 21:00, gdy w tempie poprzednich nocy o 7:00 zostałoby mniej niż 10%; raz dziennie |
| Ustawienie zmienione poza aplikacją | raz dla każdej nowej wartości |
| Podsumowanie nocy | rano, bez dźwięku; 23:00–6:00, tylko noce z co najmniej 4 godzinami na baterii |

Tylko alert o szybkim zużyciu czyta `dumpsys batterystats`, żeby podać aplikacje, które zużyły najwięcej.

## Aktualizacje

Gdy działa Shizuku, aplikacja dwa razy na dobę sprawdza [wydania](../../../releases) tego repozytorium, pobiera nowszą wersję przez
sieć bez limitu danych i instaluje ją w tle. Czeka, gdy używasz aplikacji albo trwa pomiar ładowania. Możesz sprawdzić od razu
albo wyłączyć tę funkcję w **Ustawienia → Aktualizacje**. Bez Shizuku aplikacja nie łączy się z siecią wcale.

- Sama aplikacja nie ma uprawnienia `INTERNET`. Plik pobiera osobny proces uruchomiony przez Shizuku
  ([`UpdateFetcher.kt`](../app/src/main/java/pl/foxsoftware/batterywatch/update/UpdateFetcher.kt)), tylko po HTTPS i tylko z GitHuba.
- Zapytanie nie zawiera danych o Tobie ani o telefonie. GitHub widzi Twój adres IP, jak przy każdym pobieraniu.
- Przed instalacją aplikacja sprawdza sumę SHA-256, nazwę pakietu i wersję. Android odrzuci plik podpisany innym kluczem.

## Bezpieczeństwo

- **Brak uprawnienia `INTERNET`.** CI sprawdza to w gotowym APK. Z siecią łączy się tylko opisany wyżej kod aktualizacji.
- Dane systemowe czyta `dumpsys` (`batterystats`, `power`, `alarm`, `jobscheduler`, `deviceidle`, `activity`, `appops`, `companiondevice`)
  tylko przy otwartej aplikacji. Próbka historii co 15 minut go nie wywołuje, z wyjątkiem chwili, gdy ma się pojawić alert o szybkim zużyciu.
- Zmiany wykonują się dopiero po Twoim dotknięciu. Każda zapisuje poprzednią wartość i można ją cofnąć. Wyjątki to zatrzymanie
  aplikacji, które nie zmienia żadnego ustawienia, i wyzerowanie statystyk baterii. Mocne ograniczenie, zatrzymanie i kroki planu wymagają potwierdzenia.
- Z Shizuku polecenia działają jako użytkownik shell, który ma dostęp do sieci. Tam gwarancją jest sam kod:
  stała lista poleceń, bez dowolnych danych wejściowych.
- Uprawnienia nadawane przez ADB są silne (`WRITE_SECURE_SETTINGS`, `DUMP`). Instaluj tylko APK zbudowane z tego kodu albo pobrane
  z [Releases](../../../releases).

Każdy APK w Releases buduje GitHub Actions z oznaczonego tagu, razem z sumą SHA-256 i poświadczeniem pochodzenia:

```bash
gh attestation verify BatteryWatch-*.apk --repo Jack4B/BatteryWatch
```

## Raport dla AI

**Diagnoza → Plan naprawy → Raport dla AI** składa jeden tekst do wklejenia w dowolnego asystenta AI. Możesz dopisać własne pytanie,
a potem skopiować raport, udostępnić go jako tekst albo zapisać w Pobranych. Aplikacja niczego sama nie wysyła. Odpowiedź AI nic nie zmienia, dopóki nie wgrasz jej jako presetu i nie zatwierdzisz listy.

- **Polecenie i zasady:** ocena, przyczyny z liczbami, plan naprawy i sposób sprawdzenia efektu. AI ma nie ruszać chronionych aplikacji
  i proponować tylko zmiany, które da się cofnąć.
- **Dane:** zużycie od ostatniego ładowania, ustawienia, podejrzani z powodami, aplikacje, wakelocki, powody wybudzeń, plan aplikacji,
  zrobione zmiany, ostatnie dni, noce i ładowania. Brakujące źródła są wymienione na końcu. Raport mówi też, że ustawienie zmieniło się
  poza aplikacją i że statystyki wyzerowano bez pełnego ładowania.
- **Prywatność:** raport zawiera nazwy Twoich aplikacji. Aplikacje z innych profili nie mają nazw, a adresy e-mail, konta i inne dane
  z listy w następnym punkcie są usuwane. Przed skopiowaniem widzisz całą treść.
- Nazwy aplikacji i wakelocków tracą znaki formatowania, a AI ma je traktować jako dane, a nie polecenia.

## Preset z AI

Raport prosi asystenta, żeby na końcu odpowiedzi dodał blok JSON. **Diagnoza → Plan naprawy → Wgraj preset** znajduje ten blok
we wklejonej odpowiedzi albo w pliku i pokazuje, co by zmienił. Zmienia się tylko to, co zaznaczysz.

```json
{
  "batterywatch_preset": 1,
  "name": "Przykład",
  "apps": [
    {"package": "com.example.shop", "action": "safe", "caution": false, "reason": "40 zadań na godzinę"}
  ],
  "settings": {"screen_timeout_seconds": 30, "auto_brightness": true, "wifi_scan_always": false, "bluetooth_scan_always": false}
}
```

- **Zamknięta lista:** `action` to `safe` albo `strong` (dwa zestawy z karty aplikacji), a ustawienia są tylko te cztery. Polecenia, inne
  ustawienia i nieznane pola są pomijane, a ekran podaje ich liczbę. Najwyżej 40 aplikacji.
- **Ochrona:** aplikacji chronionych, oznaczonych „Nie ruszaj” i niezainstalowanych nie da się zaznaczyć. Ochrona jest sprawdzana jeszcze
  raz tuż przed każdą zmianą.
- **Ostrożność:** pozycje oznaczone przez AI i każda `strong` nie są domyślnie zaznaczone.
- **Najpierw kopia:** przed pierwszą zmianą zapisujemy obecne ograniczenia zaznaczonych aplikacji i cztery ustawienia. Aplikacji, której
  stanu nie da się odczytać, nie ruszamy. Aplikacja trzyma pięć ostatnich kopii, a każda trafia też do Pobranych jako
  `batterywatch-backup-….json`.
- **Przywracanie:** przycisk przy kopii albo wczytanie pliku, także po ponownej instalacji. Uszkodzona lub zmieniona kopia jest odrzucana w całości.

## Raport błędu

Otwórz **Ustawienia → Pomoc** albo dotknij **Zgłoś błąd** przy komunikacie o błędzie. Aplikacja przygotuje raport w układzie
formularza na GitHubie: wersja, model telefonu, uprawnienia, stan Shizuku i ostatnie błędy. Najpierw widzisz całą treść,
a potem ją kopiujesz, udostępniasz jako `.md` lub `.zip` albo zapisujesz w Pobranych. Po nieoczekiwanym zamknięciu
aplikacja sama zaproponuje raport przy następnym uruchomieniu.

Adresy e-mail, nazwy kont, nazwy sieci Wi-Fi, adresy IP i numery seryjne są usuwane przed zapisem do dziennika
(do 200 KB, tylko na telefonie). Pierwsze linie zrzutów systemowych trafiają do raportu tylko wtedy, gdy to włączysz.
Aplikacja nigdy niczego sama nie wysyła.

Gotowy raport wklej w [zgłoszenie](../../../issues). Nie wklejaj pełnego zrzutu `batterystats`,
bo zawiera on dane osobowe.

## Budowanie ze źródeł

```bash
# JDK 17+ (np. dołączony do Android Studio) i Android SDK
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./setup_permissions.sh
```

### Testy

```bash
./gradlew testDebugUnitTest lint
```

Parser i reguły diagnozy są sprawdzane na prawdziwym, **zanonimizowanym** zrzucie `batterystats`
z OnePlus CPH2609 ([`app/src/test/resources`](../app/src/test/resources)). Adresy e-mail i nazwy
aplikacji firm trzecich zostały w nim zastąpione wartościami `example.com` i `com.example.appNN`.

Jeśli chcesz dodać zrzut z własnego telefonu (`adb shell dumpsys batterystats > dump.txt`),
przed publikacją usuń z niego adresy e-mail i listę zainstalowanych aplikacji.

### Struktura projektu

```
app/src/main/java/pl/foxsoftware/batterywatch/
├── data/       odczyt urządzenia, bazy historii i sesji ładowania
│   ├── dumps/  parsery dumpsys power, deviceidle, alarm, jobscheduler, activity
│   └── diag/   dziennik diagnostyki, zapis awarii, usuwanie danych osobowych, raport błędu
├── domain/     reguły diagnozy (FindingsEngine), DrainSuspectsEngine, reguły ochrony, zmiany i cofanie
├── state/      stan wspólny dla ekranów: uprawnienia, analiza, akcje, komunikaty
├── update/     aktualizacja w tle przez Shizuku
├── charging/   usługa monitora ładowania i jej automatyczne uruchamianie
├── overlay/    pływająca nakładka
└── ui/         ekrany Jetpack Compose, ViewModel na każdy obszar, motyw
```

### Tłumaczenia

Skopiuj [`res/values/strings.xml`](../app/src/main/res/values/strings.xml) do `res/values-xx/` i dodaj język w
[`locales_config.xml`](../app/src/main/res/xml/locales_config.xml). `TranslationsTest` sprawdza, czy każdy język ma te same klucze i argumenty.
